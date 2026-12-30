package com.ticketflow.assistant;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpClientErrorException;

@Component
@ConditionalOnProperty(name = "ticketflow.telegram.enabled", havingValue = "true")
class TelegramBookings {
    private final RestClient client;

    TelegramBookings(@Value("${ticketflow.telegram.booking-url}") String url,
            @Value("${TICKETFLOW_TELEGRAMBOOKING_TOKEN:}") String token) {
        if (token.length() < 32) throw new IllegalStateException("Identité interne Telegram requise");
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(3));
        client = RestClient.builder().baseUrl(url).requestFactory(factory)
                .defaultHeader("X-TicketFlow-Telegram-Token", token).build();
    }

    String read(String owner, Long id) {
        try {
            List<Reservation> results = client.get().uri(uri -> {
                uri.path("/internal/assistant/bookings");
                if (id != null) uri.queryParam("id", id);
                return uri.build();
            }).header("X-TicketFlow-Owner", owner).retrieve().body(new ParameterizedTypeReference<>() {});
            if (results == null) return "Réservations indisponibles. Réessayez dans un instant.";
            if (results.isEmpty()) return "Vous n’avez aucune réservation.";
            return String.join("\n", results.stream().map(Reservation::line).toList());
        } catch (HttpClientErrorException.NotFound unavailable) {
            return "Réservation introuvable dans votre compte.";
        } catch (RestClientException unavailable) {
            return "Réservations indisponibles. Réessayez dans un instant.";
        }
    }

    record Reservation(long id, String eventName, Integer quantity, String status) {
        String line() {
            String title = eventName == null ? "Événement" : eventName;
            return "Réservation n° " + id + " · " + title + (quantity == null ? "" : " · " + quantity + " place(s)") + " · " + label();
        }

        private String label() {
            return switch (status) {
                case "TEMPORARY" -> "temporaire";
                case "CONFIRMED" -> "confirmée";
                case "EXPIRED" -> "expirée";
                case "CANCELLED" -> "annulée";
                case "CANCELLING" -> "annulation en cours";
                default -> "en cours ou indisponible (voir TicketFlow)";
            };
        }
    }
}
