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
    private static final Set<String> SEARCH_FIELDS = Set.of("q", "category", "city", "from", "to", "priceBelowMad", "startsAfter");
    private static final McpJsonMapper JSON = new JacksonMcpJsonMapper(JsonMapper.builder().build());
    private final PublicCatalogue catalogue;

    CatalogueTools(PublicCatalogue catalogue) {
        this.catalogue = catalogue;
    }

    Tool searchTool() {
        return tool("search_public_events", "Chercher au plus six événements publiés en combinant tous les filtres.", """
                {"type":"object","additionalProperties":false,
                 "properties":{
                   "q":{"type":"string","maxLength":100},
                   "category":{"type":"string","minLength":1,"maxLength":100},
                   "city":{"type":"string","minLength":1,"maxLength":100},
                   "from":{"type":"string","pattern":"^[0-9]{4}-[0-9]{2}-[0-9]{2}$"},
                   "to":{"type":"string","pattern":"^[0-9]{4}-[0-9]{2}-[0-9]{2}$"},
                   "priceBelowMad":{"type":"number","minimum":0,"maximum":99999999.99},
                   "startsAfter":{"type":"string","pattern":"^[0-9]{2}:[0-9]{2}$"}
                 }}
                """);
    }

    Tool detailTool() {
        return tool("get_public_event", "Lire la fiche publique par identifiant.", """
                {"type":"object","additionalProperties":false,"required":["id"],
                 "properties":{"id":{"type":"integer","minimum":1,"maximum":9223372036854775807}}}
                """);
    }

    CallToolResult search(Map<String, Object> arguments) {
        Map<String, Object> filters = arguments == null ? Map.of() : arguments;
        if (!SEARCH_FIELDS.containsAll(filters.keySet())) {
            return error("INVALID_ARGUMENTS");
        }
        try {
            String q = text(filters, "q");
            String city = text(filters, "city");
            String category = text(filters, "category");
            String from = text(filters, "from");
            String to = text(filters, "to");
            String startsAfter = text(filters, "startsAfter");
            Object price = filters.get("priceBelowMad");
            if (filters.containsKey("priceBelowMad") && (!(price instanceof Number)
                    || !price.toString().matches("[0-9]{1,8}(\\.[0-9]{1,2})?"))) {
                return error("INVALID_ARGUMENTS");
            }
            var result = catalogue.search(q == null ? "" : q, MAX_RESULTS, category, city, from, to,
                    price == null ? null : price.toString(), startsAfter);
            if (result == null || result.events() == null || result.unverifiedCriteria() == null) {
                return error("CATALOGUE_UNAVAILABLE");
            }
            return structured(Map.of("events", result.events().stream().limit(MAX_RESULTS).toList(),
                    "hasMore", result.hasMore(), "unverifiedCriteria", result.unverifiedCriteria()));
        } catch (IllegalArgumentException | FeignException.BadRequest invalid) {
            return error("INVALID_ARGUMENTS");
        } catch (FeignException unavailable) {
            return error("CATALOGUE_UNAVAILABLE");
        }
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

    private static String text(Map<String, Object> arguments, String name) {
        if (!arguments.containsKey(name)) return null;
        if (!(arguments.get(name) instanceof String value) || value.length() > MAX_QUERY
                || (!"q".equals(name) && value.isBlank())) {
            throw new IllegalArgumentException("Filtre invalide");
        }
        return value.strip();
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
