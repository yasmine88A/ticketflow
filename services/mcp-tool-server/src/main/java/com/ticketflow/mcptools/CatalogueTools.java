package com.ticketflow.mcptools;

import feign.FeignException;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class CatalogueTools {
    private static final int MAX_RESULTS = 6;
    private static final int MAX_QUERY = 100;
    private static final McpJsonMapper JSON = new JacksonMcpJsonMapper(JsonMapper.builder().build());
    private final PublicCatalogue catalogue;

    CatalogueTools(PublicCatalogue catalogue) {
        this.catalogue = catalogue;
    }

    Tool searchTool() {
        return tool("search_public_events", "Chercher au plus six événements publiés par nom.", """
                {"type":"object","additionalProperties":false,
                 "properties":{"q":{"type":"string","maxLength":100}}}
                """);
    }

    Tool detailTool() {
        return tool("get_public_event", "Lire la fiche publique par identifiant.", """
                {"type":"object","additionalProperties":false,"required":["id"],
                 "properties":{"id":{"type":"integer","minimum":1,"maximum":9223372036854775807}}}
                """);
    }

    CallToolResult search(Map<String, Object> arguments) {
        if (arguments == null || arguments.isEmpty()) {
            return searchCatalogue("");
        }
        if (!arguments.keySet().equals(Set.of("q")) || !(arguments.get("q") instanceof String query)
                || query.length() > MAX_QUERY) {
            return error("INVALID_ARGUMENTS");
        }
        return searchCatalogue(query.strip());
    }

    CallToolResult detail(Map<String, Object> arguments) {
        if (arguments == null || !arguments.keySet().equals(Set.of("id"))
                || !(arguments.get("id") instanceof Integer || arguments.get("id") instanceof Long)
                || ((Number) arguments.get("id")).longValue() < 1) {
            return error("INVALID_ARGUMENTS");
        }
        long id = ((Number) arguments.get("id")).longValue();
        try {
            var event = catalogue.detail(id);
            if (event == null || event.id() != id) {
                return error("CATALOGUE_UNAVAILABLE");
            }
            return structured(Map.of("event", event));
        } catch (FeignException.NotFound hiddenOrAbsent) {
            return structured(Map.of());
        } catch (FeignException unavailable) {
            return error("CATALOGUE_UNAVAILABLE");
        }
    }

    private CallToolResult searchCatalogue(String query) {
        try {
            var events = catalogue.search(query, MAX_RESULTS);
            if (events == null) {
                return error("CATALOGUE_UNAVAILABLE");
            }
            return structured(Map.of("events", events.stream().limit(MAX_RESULTS).toList()));
        } catch (FeignException unavailable) {
            return error("CATALOGUE_UNAVAILABLE");
        }
    }

    private static Tool tool(String name, String description, String inputSchema) {
        return Tool.builder().name(name).description(description).inputSchema(JSON, inputSchema)
                .annotations(new ToolAnnotations(null, true, false, true, false, false)).build();
    }

    private static CallToolResult structured(Map<String, ?> value) {
        try {
            return CallToolResult.builder().structuredContent(value).addTextContent(JSON.writeValueAsString(value)).build();
        } catch (IOException invalidOutput) {
            return error("CATALOGUE_UNAVAILABLE");
        }
    }

    private static CallToolResult error(String code) {
        return CallToolResult.builder().isError(true).addTextContent(code).build();
    }
}
