package com.ticketflow.mcptools;

import feign.FeignException;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

@Component
class PersonalTools {
    static final String OWNER_HEADER = "X-TicketFlow-Owner";
    static final String LIST = "get_my_bookings";
    static final String DETAIL = "get_booking_status";
    private final PersonalBookings bookings;
    private final String bookingToken;

    PersonalTools(PersonalBookings bookings, @Value("${TICKETFLOW_TELEGRAMBOOKING_TOKEN:}") String bookingToken) {
        this.bookings = bookings;
        this.bookingToken = bookingToken;
    }

    CallToolResult list(String owner, Map<String, Object> arguments) {
        if (arguments != null && !arguments.isEmpty()) return CatalogueTools.error("INVALID_ARGUMENTS");
        return read(owner, null);
    }

    CallToolResult detail(String owner, Map<String, Object> arguments) {
        if (arguments == null || !arguments.keySet().equals(Set.of("id"))
                || !(arguments.get("id") instanceof Integer || arguments.get("id") instanceof Long)
                || ((Number) arguments.get("id")).longValue() < 1) {
            return CatalogueTools.error("INVALID_ARGUMENTS");
        }
        return read(owner, ((Number) arguments.get("id")).longValue());
    }

    private CallToolResult read(String owner, Long id) {
        if (owner == null || owner.isBlank() || bookingToken.length() < 32) {
            return CatalogueTools.error("AUTHENTICATION_REQUIRED");
        }
        try {
            var rows = bookings.read(owner, bookingToken, id);
            if (rows == null || rows.size() > 10 || (id != null && (rows.size() != 1 || id != rows.getFirst().id()))) {
                return CatalogueTools.error("BOOKINGS_UNAVAILABLE");
            }
            return CatalogueTools.structured(Map.of("bookings", rows, "found", true));
        } catch (FeignException.NotFound hiddenOrAbsent) {
            return CatalogueTools.structured(Map.of("bookings", List.of(), "found", false));
        } catch (FeignException unavailable) {
            return CatalogueTools.error("BOOKINGS_UNAVAILABLE");
        }
    }

    @FeignClient(name = "personal-bookings", url = "${ticketflow.mcp.booking-url}")
    interface PersonalBookings {
        @GetMapping("/internal/assistant/bookings")
        List<Reservation> read(@RequestHeader(OWNER_HEADER) String owner,
                               @RequestHeader("X-TicketFlow-Telegram-Token") String serviceToken,
                               @RequestParam(value = "id", required = false) Long id);
    }

    record Reservation(long id, String eventName, Integer quantity, String status) {}
}
