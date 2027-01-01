package com.ticketflow.mcptools;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "public-catalogue", url = "${ticketflow.mcp.catalogue-url}")
interface PublicCatalogue {
    @GetMapping("/api/v1/events/search")
    SearchResult search(@RequestParam("q") String query, @RequestParam("size") int size,
            @RequestParam("category") String category, @RequestParam("city") String city,
            @RequestParam("from") String from, @RequestParam("to") String to,
            @RequestParam("priceBelowMad") String priceBelowMad, @RequestParam("startsAfter") String startsAfter);

    @GetMapping("/api/v1/events/{id}")
    PublicEvent detail(@PathVariable("id") long id);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PublicEvent(long id, String name, String startsAt, String venue, String category,
                       BigDecimal priceMad, String availability, String city, String startsAtLocal) {}

    record SearchResult(List<PublicEvent> events, boolean hasMore, List<String> unverifiedCriteria) {}
}
