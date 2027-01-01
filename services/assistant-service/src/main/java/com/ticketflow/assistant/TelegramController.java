package com.ticketflow.assistant;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
@ConditionalOnProperty(name = "ticketflow.telegram.enabled", havingValue = "true")
class TelegramController {
    private static final int MAX_BODY = 16 * 1024;
    private static final Pattern LINK = Pattern.compile("/start ([A-Za-z0-9_-]{43})");
    private static final Pattern RESERVATION = Pattern.compile("/reservation ([1-9][0-9]{0,17})");
    private static final Pattern BOOKING_QUESTION = Pattern.compile(
            "^(?:(?:quel est le statut de|où en est) )?(?:ma |la )?réservation(?: n[°ºo])? +([1-9][0-9]{0,17})[ ?.]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern LIST_QUESTION = Pattern.compile(
            "^(?:(?:montre-moi|affiche|voir|liste|quelles sont) )?mes réservations[ ?.]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PUBLIC_SEARCH = Pattern.compile(
            "^(?:je cherche|recherche|trouve(?:-moi)?) +.+$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PERSONAL_LANGUAGE = Pattern.compile(
            "\\b(?:réservations?|paiements?|billets?|remboursements?|e-mail|mon compte|mes données)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final String HELP = "Commandes disponibles : /evenements, /reservations et /reservation NUMERO. "
            + "L’assistant est en lecture seule. Pour lier un compte, ouvrez Mes réservations → Telegram dans TicketFlow.";
    private final TelegramStore store;
    private final TelegramBookings bookings;
    private final CatalogueMcpClient catalogue;
    private final ConversationSearch search;
    private final JsonMapper json;
    private final byte[] secret;
    private final boolean demo;

    TelegramController(TelegramStore store, TelegramBookings bookings, CatalogueMcpClient catalogue,
            ConversationSearch search, JsonMapper json,
            @Value("${TICKETFLOW_TELEGRAMWEBHOOK_TOKEN:}") String secret,
            @Value("${ticketflow.telegram.demo:false}") boolean demo) {
        if (!secret.matches("[A-Za-z0-9_-]{32,256}")) throw new IllegalStateException("Secret de webhook Telegram requis");
        this.store = store;
        this.bookings = bookings;
        this.catalogue = catalogue;
        this.search = search;
        this.json = json;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.demo = demo;
    }

    @GetMapping("/api/v1/me/telegram")
    ResponseEntity<LinkStatus> status(@AuthenticationPrincipal Jwt jwt) {
        return uncached(new LinkStatus(store.linked(jwt.getSubject()), demo));
    }

    @PostMapping("/api/v1/me/telegram/link-code")
    ResponseEntity<TelegramStore.Code> code(@AuthenticationPrincipal Jwt jwt) {
        return uncached(store.issue(jwt.getSubject(), Instant.now()));
    }

    @DeleteMapping("/api/v1/me/telegram")
    ResponseEntity<Void> revoke(@AuthenticationPrincipal Jwt jwt) {
        store.revoke(jwt.getSubject());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/webhooks/telegram")
    ResponseEntity<?> webhook(HttpServletRequest request) throws IOException {
        String supplied = request.getHeader("X-Telegram-Bot-Api-Secret-Token");
        if (supplied == null || !MessageDigest.isEqual(secret, supplied.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) return ResponseEntity.status(413).build();
        JsonNode update;
        try {
            update = json.readTree(body);
        } catch (JacksonException invalid) {
            return ResponseEntity.badRequest().build();
        }
        if (update == null || !update.isObject()) return ResponseEntity.badRequest().build();
        JsonNode message = update.path("message");
        JsonNode chat = message.path("chat");
        JsonNode sender = message.path("from");
        long chatId = chat.path("id").asLong(-1);
        long id = update.path("update_id").asLong(-1);
        long sentAt = message.path("date").asLong(-1);
        Instant now = Instant.now();
        if (id < 0 || chatId < 1 || !"private".equals(chat.path("type").asText())
                || sender.path("id").asLong(-1) != chatId || sender.path("is_bot").asBoolean(true)
                || sentAt < now.minusSeconds(600).getEpochSecond() || sentAt > now.plusSeconds(60).getEpochSecond()) {
            return ResponseEntity.ok().build();
        }
        String text = message.path("text").asText("").strip();
        var link = LINK.matcher(text);
        String code = text.length() <= 256 && link.matches() ? link.group(1) : null;
        var result = store.accept(id, chatId, code, now);
        String reply = switch (result) {
            case IGNORE -> null;
            case LINKED -> "Compte TicketFlow lié. Utilisez /reservations.";
            case INVALID_CODE -> "Ce code est invalide, expiré ou inutilisable pour ce compte Telegram.";
            case COMMAND -> text.length() <= 256 ? command(chatId, text) : "Limitez votre message à 256 caractères.";
        };
        if (reply == null) return ResponseEntity.ok().build();
        return uncached(demo ? Map.of("reply", reply) : Map.of("method", "sendMessage", "chat_id", chatId, "text", reply));
    }

    private String command(long chat, String text) {
        if (text.equals("/evenements") || text.startsWith("/evenements ")) {
            String query = text.substring("/evenements".length()).strip();
            if (query.length() > 100) return "Limitez la recherche d’événements à 100 caractères.";
            try {
                var events = catalogue.search(query);
                if (events.isEmpty()) return "Aucun événement publié trouvé.";
                return "Événements publiés\n" + String.join("\n", events.stream().limit(5)
                        .map(event -> "• " + event.name() + " · " + event.venue()).toList());
            } catch (ResponseStatusException unavailable) {
                return "Catalogue indisponible. Réessayez dans un instant.";
            }
        }
        var match = text.startsWith("/") ? RESERVATION.matcher(text) : BOOKING_QUESTION.matcher(text);
        boolean detail = match.matches();
        if (!detail && !text.equals("/reservations") && !LIST_QUESTION.matcher(text).matches()) {
            if (!PUBLIC_SEARCH.matcher(text).matches() || PERSONAL_LANGUAGE.matcher(text).find()) return HELP;
            try {
                var turn = search.answer(text, null);
                if (turn.events().isEmpty()) return turn.message();
                return turn.message() + "\n" + String.join("\n", turn.events().stream().limit(5)
                        .map(event -> "• " + event.name() + " · " + event.venue() + " · " + event.startsAtLocal()).toList());
            } catch (ResponseStatusException unavailable) {
                return "Catalogue indisponible. Réessayez dans un instant.";
            }
        }
        Long id = detail ? Long.valueOf(match.group(1)) : null;
        return store.owner(chat).map(owner -> bookings.read(owner, id))
                .orElse("Liez votre compte depuis Mes réservations → Telegram dans TicketFlow.");
    }

    private <T> ResponseEntity<T> uncached(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    record LinkStatus(boolean linked, boolean demo) {}
}
