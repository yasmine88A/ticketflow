package com.ticketflow.assistant;

import com.ticketflow.assistant.CatalogueMcpClient.PublicEvent;
import com.ticketflow.assistant.SearchIntent.Criteria;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class ConversationSearch {
    private static final ZoneId CATALOGUE_ZONE = ZoneId.of("Africa/Casablanca");
    private static final Duration CONTEXT_TTL = Duration.ofMinutes(15);
    private static final int MAX_CONTEXTS = 1000;
    private static final Map<String, String> CRITERIA_LABELS = Map.of(
            "city", "la ville", "category", "la catégorie", "dates", "la date",
            "priceBelowMad", "le prix", "startTime", "la date ou l’horaire");

    private final LinkedHashMap<UUID, Context> contexts = new LinkedHashMap<>();
    private final CatalogueMcpClient catalogue;
    private final SearchInterpreter interpreter;

    ConversationSearch(CatalogueMcpClient catalogue, SearchInterpreter interpreter) {
        this.catalogue = catalogue;
        this.interpreter = interpreter;
    }

    Turn answer(String question, UUID conversationId) {
        var rules = FrenchSearchRules.interpret(question);
        var proposed = rules.unsupported() ? Optional.<SearchIntent>empty()
                : interpreter.propose(question).filter(intent -> intent.matches(rules));
        var parsed = proposed.orElse(rules);
        String interpretation = proposed.isPresent() ? "LLM" : "RULES";
        if (parsed.unsupported()) {
            return clarify("Je ne peux pas vérifier tous les critères de cette demande. Précisez le nom ou la catégorie, "
                    + "la ville, les dates et un prix exprimé par « moins de … DH ».", conversationId, interpretation);
        }
        Criteria criteria;
        if (parsed.followUp()) {
            Context previous = get(conversationId);
            if (previous == null) {
                return clarify("Je n’ai plus la recherche de départ. Indiquez à nouveau la ville, les dates et le budget.",
                        null, interpretation);
            }
            criteria = refine(previous.criteria(), parsed.startsAfter());
        } else {
            criteria = resolve(parsed);
        }
        if ((criteria.from() == null) != (criteria.to() == null)
                || (criteria.from() != null && (criteria.to().isBefore(criteria.from())
                || ChronoUnit.DAYS.between(criteria.from(), criteria.to()) > 31))
                || (criteria.startsAfter() != null && criteria.from() == null)) {
            return clarify("Précisez une période valide de 32 jours au maximum, par exemple ce week-end.",
                    conversationId, interpretation);
        }
        var result = catalogue.search(criteria);
        UUID id = remember(conversationId, criteria);
        String message;
        if (!result.unverifiedCriteria().isEmpty()) {
            var missing = result.unverifiedCriteria().stream().map(key -> CRITERIA_LABELS.getOrDefault(key, "un critère")).toList();
            message = result.events().isEmpty() ? "Je n’ai pas pu vérifier " : "Pour d’autres événements, je n’ai pas pu vérifier ";
            message += String.join(", ", missing) + " faute d’informations dans le catalogue.";
        } else if (result.events().isEmpty()) {
            message = "Aucun événement publié ne correspond.";
        } else {
            message = result.hasMore() ? "Voici les six premiers événements qui correspondent." : "Voici les événements qui correspondent.";
        }
        return new Turn(result.events(), message, id, criteria, interpretation);
    }

    private static Criteria resolve(SearchIntent intent) {
        LocalDate from = intent.from();
        LocalDate to = intent.to();
        if (intent.period() == SearchIntent.Period.THIS_WEEKEND) {
            LocalDate today = LocalDate.now(CATALOGUE_ZONE);
            from = today.getDayOfWeek() == DayOfWeek.SUNDAY ? today.minusDays(1)
                    : today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY));
            to = from.plusDays(1);
        }
        return new Criteria(intent.q(), intent.category(), intent.city(), from, to,
                intent.priceBelowMad(), intent.startsAfter());
    }

    private static Criteria refine(Criteria previous, LocalTime time) {
        LocalTime after = previous.startsAfter() == null || time.isAfter(previous.startsAfter()) ? time : previous.startsAfter();
        return new Criteria(previous.q(), previous.category(), previous.city(), previous.from(), previous.to(),
                previous.priceBelowMad(), after);
    }

    private Turn clarify(String message, UUID id, String interpretation) {
        Context previous = get(id);
        return new Turn(List.of(), message, previous == null ? null : id, previous == null ? null : previous.criteria(),
                interpretation);
    }

    private synchronized Context get(UUID id) {
        Instant now = Instant.now();
        contexts.values().removeIf(context -> !context.expiresAt().isAfter(now));
        return contexts.get(id);
    }

    synchronized void clear(UUID id) { contexts.remove(id); }

    private synchronized UUID remember(UUID candidate, Criteria criteria) {
        Instant now = Instant.now();
        contexts.values().removeIf(context -> !context.expiresAt().isAfter(now));
        UUID id = contexts.containsKey(candidate) ? candidate : UUID.randomUUID();
        contexts.remove(id);
        if (contexts.size() >= MAX_CONTEXTS) contexts.pollFirstEntry();
        contexts.put(id, new Context(criteria, now.plus(CONTEXT_TTL)));
        return id;
    }

    record Turn(List<PublicEvent> events, String message, UUID conversationId, Criteria criteria, String interpretation) {}
    private record Context(Criteria criteria, Instant expiresAt) {}
}
