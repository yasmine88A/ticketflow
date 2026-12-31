package com.ticketflow.assistant;

import io.modelcontextprotocol.client.McpAsyncClient;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "ticketflow.telegram.enabled", havingValue = "true")
class TelegramBookings {
    private static final String OWNER_HEADER = "X-TicketFlow-Owner";
    private static final String UNAVAILABLE = "Réservations indisponibles. Réessayez dans un instant.";
    private final McpAsyncClient client;
    private final JsonMapper json;

    TelegramBookings(@Value("${ticketflow.assistant.mcp-url}") String url,
            @Value("${TICKETFLOW_MCPPERSONAL_TOKEN:}") String token, JsonMapper json) {
        if (token.length() < 32) throw new IllegalStateException("Identité MCP personnelle requise");
        this.json = json;
        var transport = HttpClientStreamableHttpTransport.builder(url).endpoint("/mcp/personal")
                .openConnectionOnStartup(false).resumableStreams(false)
                .connectTimeout(Duration.ofSeconds(1)).maxResponseSize(32 * 1024)
                .customizeRequest(builder -> builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .httpRequestCustomizer((builder, method, uri, body, context) -> {
                    if (context.get(OWNER_HEADER) instanceof String owner) builder.header(OWNER_HEADER, owner);
                }).build();
        client = McpClient.async(transport).requestTimeout(Duration.ofSeconds(4))
                .initializationTimeout(Duration.ofSeconds(2)).build();
    }

    @PreDestroy
    void close() {
        client.close();
    }

    String read(String owner, Long id) {
        if (owner == null || !owner.matches("[A-Za-z0-9_.:-]{1,255}")) return UNAVAILABLE;
        try {
            var call = CallToolRequest.builder().name(id == null ? "get_my_bookings" : "get_booking_status")
                    .arguments(id == null ? Map.of() : Map.of("id", id)).build();
            var context = McpTransportContext.create(Map.of(OWNER_HEADER, owner));
            var response = client.callTool(call).contextWrite(ctx -> ctx.put(McpTransportContext.KEY, context)).block();
            if (response == null || Boolean.TRUE.equals(response.isError())) return UNAVAILABLE;
            var result = json.convertValue(response.structuredContent(), BookingResult.class);
            if (result == null || result.bookings() == null || result.bookings().size() > 10) return UNAVAILABLE;
            if (!result.found()) return "Réservation introuvable dans votre compte.";
            if (id != null && (result.bookings().size() != 1 || result.bookings().getFirst().id() != id)) return UNAVAILABLE;
            if (result.bookings().isEmpty()) return "Vous n’avez aucune réservation.";
            return String.join("\n", result.bookings().stream().map(Reservation::line).toList());
        } catch (RuntimeException unavailable) {
            return UNAVAILABLE;
        }
    }

    record BookingResult(List<Reservation> bookings, boolean found) {}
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
