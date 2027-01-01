package com.ticketflow.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ChatCompletionsInterpreterTest {
    @Test
    void followsTheChatCompletionsContractAndFallsBackOnProviderFailure() throws Exception {
        var json = JsonMapper.builder().build();
        var receivedQuestion = new AtomicReference<String>();
        var receivedModel = new AtomicReference<String>();
        var receivedAuth = new AtomicReference<String>();
        var proposal = new AtomicReference<>("""
                {"q":null,"category":"Atelier","city":"Casablanca","period":null,"from":null,"to":null,
                 "priceBelowMad":null,"startsAfter":null,"followUp":false,"unsupported":false}
                """);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                var body = json.readTree(exchange.getRequestBody().readAllBytes());
                receivedQuestion.set(body.path("messages").path(1).path("content").asText());
                receivedModel.set(body.path("model").asText());
                receivedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                if (proposal.get() == null) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                var reply = json.writeValueAsString(Map.of("choices", new Object[] {
                        Map.of("message", Map.of("content", proposal.get()))
                })).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
            var adapter = new ChatCompletionsInterpreter(json, endpoint, "modele-de-test", "identifiant-fictif", false);
            var result = adapter.propose("Je cherche un atelier à Casablanca").orElseThrow();
            assertEquals("Casablanca", result.city());
            assertEquals("modele-de-test", receivedModel.get());
            assertEquals("Bearer identifiant-fictif", receivedAuth.get());
            assertEquals("Je cherche un atelier à Casablanca", receivedQuestion.get());
            proposal.set(null);
            assertFalse(adapter.propose("Je cherche un atelier").isPresent());
        } finally { server.stop(0); }
    }

    @Test
    void dockerOllamaRequiresExplicitOptInAndNeverUsesACloudCredentialOverHttp() {
        var json = JsonMapper.builder().build();
        String endpoint = "http://host.docker.internal:11434/v1/chat/completions";
        new ChatCompletionsInterpreter(json, endpoint, "ollama", "", true);
        assertThrows(IllegalArgumentException.class,
                () -> new ChatCompletionsInterpreter(json, endpoint, "ollama", "", false));
        assertThrows(IllegalArgumentException.class,
                () -> new ChatCompletionsInterpreter(json, endpoint, "ollama", "cle-cloud-fictive", true));
    }
}
