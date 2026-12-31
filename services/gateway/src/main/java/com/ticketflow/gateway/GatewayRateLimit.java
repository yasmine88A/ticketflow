package com.ticketflow.gateway;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(-19)
class GatewayRateLimit implements WebFilter {
    private static final long WINDOW = Duration.ofMinutes(1).toNanos();
    private static final int MAX_BUCKETS = 10000;
    private static final byte[] LIMITED = """
            {"status":429,"title":"Trop de requêtes","detail":"Réessayez dans un instant."}
            """.getBytes(StandardCharsets.UTF_8);
    private final Map<String, Integer> counts = new HashMap<>();
    private final int api;
    private final int assistant;
    private final int webhook;
    private long windowStart = System.nanoTime();

    GatewayRateLimit(@Value("${ticketflow.rate.api-per-minute:1800}") int api,
                     @Value("${ticketflow.rate.assistant-per-minute:75}") int assistant,
                     @Value("${ticketflow.rate.telegram-per-minute:240}") int webhook) {
        if (api < 1 || assistant < 1 || webhook < 1) throw new IllegalArgumentException("Limites de débit positives requises.");
        this.api = api;
        this.assistant = assistant;
        this.webhook = webhook;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var request = exchange.getRequest();
        String path = request.getPath().value();
        if (request.getMethod() == HttpMethod.OPTIONS) return chain.filter(exchange);
        String group;
        int limit;
        if (path.startsWith("/api/v1/assistant/")) {
            group = "assistant";
            limit = assistant;
        } else if (path.equals("/webhooks/telegram")) {
            group = "telegram";
            limit = webhook;
        } else if (path.startsWith("/api/")) {
            group = "api";
            limit = api;
        } else {
            return chain.filter(exchange);
        }
        var remote = request.getRemoteAddress();
        String peer = remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
        return exchange.getPrincipal().map(principal -> "subject:" + principal.getName()).defaultIfEmpty("peer:" + peer)
                .flatMap(client -> {
                    int retry = reserve(group + ':' + client, limit, System.nanoTime());
                    if (retry == 0) return chain.filter(exchange);
                    var response = exchange.getResponse();
                    response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
                    response.getHeaders().set(HttpHeaders.RETRY_AFTER, Integer.toString(retry));
                    response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
                    return response.writeWith(Mono.just(response.bufferFactory().wrap(LIMITED)));
                });
    }

    synchronized int reserve(String key, int limit, long now) {
        long elapsed = now - windowStart;
        if (elapsed >= WINDOW) {
            windowStart = now;
            elapsed = 0;
            counts.clear();
        }
        var count = counts.get(key);
        if ((count != null && count >= limit) || (count == null && counts.size() >= MAX_BUCKETS)) {
            return 60 - (int) Duration.ofNanos(elapsed).toSeconds();
        }
        counts.put(key, count == null ? 1 : count + 1);
        return 0;
    }
}
