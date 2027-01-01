package com.ticketflow.assistant;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
class CatalogueMcpClient {
    private final McpSyncClient client;
    private final JsonMapper json;

    CatalogueMcpClient(McpSyncClient client, JsonMapper json) {
        this.client = client;
        this.json = json;
    }

    List<PublicEvent> search(String query) {
        return search(new SearchIntent.Criteria(query, null, null, null, null, null, null)).events();
    }

    SearchResult search(SearchIntent.Criteria criteria) {
        var results = call(CallToolRequest.builder().name("search_public_events").arguments(criteria.toolArguments()).build(),
                SearchResult.class);
        if (results.events() == null || results.events().size() > 6 || results.unverifiedCriteria() == null) {
            throw unavailable();
        }
        return results;
    }

    PublicEvent detail(long id) {
        var result = call(CallToolRequest.builder().name("get_public_event").arguments(Map.of("id", id)).build(),
                EventResult.class);
        if (result.event() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cet événement public est introuvable.");
        }
        if (result.event().id() != id) {
            throw unavailable();
        }
        return result.event();
    }

    private <T> T call(CallToolRequest request, Class<T> responseType) {
        T output;
        try {
            var result = client.callTool(request);
            output = Boolean.TRUE.equals(result.isError()) ? null : json.convertValue(result.structuredContent(), responseType);
        } catch (RuntimeException failedRequest) {
            throw unavailable();
        }
        if (output == null) {
            throw unavailable();
        }
        return output;
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Le catalogue est momentanément indisponible. Réessayez dans quelques instants.");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PublicEvent(long id, String name, String startsAt, String venue, String category,
                       BigDecimal priceMad, String availability, String city, String startsAtLocal) {}
    record SearchResult(List<PublicEvent> events, boolean hasMore, List<String> unverifiedCriteria) {}
    record EventResult(PublicEvent event) {}

    @Configuration
    static class ClientConfiguration {
        @Bean(destroyMethod = "close")
        McpSyncClient publicMcpClient(@Value("${ticketflow.assistant.mcp-url}") String url,
                @Value("${TICKETFLOW_MCP_TOKEN:}") String token) {
            if (token.length() < 32) {
                throw new IllegalStateException("Identité interne MCP requise.");
            }
            var transport = HttpClientStreamableHttpTransport.builder(url)
                    .endpoint("/mcp")
                    .openConnectionOnStartup(false)
                    .resumableStreams(false)
                    .connectTimeout(Duration.ofSeconds(1))
                    .maxResponseSize(64 * 1024)
                    .customizeRequest(builder -> builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .build();
            return McpClient.sync(transport).requestTimeout(Duration.ofSeconds(5))
                    .initializationTimeout(Duration.ofSeconds(2)).build();
        }
    }
}
