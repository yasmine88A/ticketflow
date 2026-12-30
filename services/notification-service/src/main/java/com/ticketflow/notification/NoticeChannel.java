package com.ticketflow.notification;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class NoticeChannel {
    private final boolean demo;
    private final Path outageFile;
    private final URI endpoint;
    private final String token;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    NoticeChannel(Environment environment, JsonMapper json,
            @Value("${ticketflow.notification.demo-outage-file:}") String outageFile,
            @Value("${TICKETFLOW_EMAIL_DELIVERY_URL:}") String endpoint,
            @Value("${TICKETFLOW_EMAIL_DELIVERY_TOKEN:}") String token) {
        this.demo = environment.acceptsProfiles(Profiles.of("demo"));
        this.outageFile = outageFile.isBlank() ? null : Path.of(outageFile);
        this.endpoint = demo || endpoint.isBlank() ? null : URI.create(endpoint);
        this.token = token;
        this.json = json;
        if (this.endpoint != null && (!"https".equals(this.endpoint.getScheme()) || this.endpoint.getHost() == null
                || this.endpoint.getUserInfo() != null || token.isBlank())) {
            throw new IllegalArgumentException("Le canal e-mail requiert une URL HTTPS et une identité de service.");
        }
    }

    boolean demo() { return demo; }

    boolean deliver(UUID id, DeliveryStore.Job job, String address) {
        if (demo) return outageFile == null || !Files.exists(outageFile);
        if (job.channel() == DeliveryStore.Channel.IN_APP) return true;
        if (endpoint == null || address == null) return false;
        try {
            String body = json.writeValueAsString(Map.of("to", address, "subject", "TicketFlow",
                    "text", job.message() + " Réservation nº " + job.bookingId() + "."));
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(4))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + token)
                    .header("Idempotency-Key", id.toString())
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            return status >= 200 && status < 300;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }
}
