package com.ticketflow.eventservice.services;

import com.ticketflow.eventservice.dto.EventResponse;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.repositories.EventRepository;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class FilteredCatalogue {
    private static final ZoneId CATALOGUE_ZONE = ZoneId.of("Africa/Casablanca");
    private final EventRepository repository;
    private final EventService events;

    public FilteredCatalogue(EventRepository repository, EventService events) {
        this.repository = repository;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public Result search(String q, String category, String city, LocalDate from, LocalDate to,
                         BigDecimal priceBelowMad, LocalTime startsAfter, int size) {
        if (q.length() > 100 || (city != null && city.length() > 100) || (category != null && category.length() > 100)
                || size < 1 || size > 20 || (from == null) != (to == null)
                || (from != null && (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > 31))
                || (startsAfter != null && from == null)
                || (priceBelowMad != null && (priceBelowMad.signum() < 0 || priceBelowMad.scale() > 2
                || priceBelowMad.compareTo(new BigDecimal("99999999.99")) > 0))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Filtres du catalogue invalides.");
        }

        Specification<Event> published = (root, query, cb) -> cb.equal(root.get("status"), EventStatus.PUBLISHED);
        if (!q.isBlank()) {
            String escaped = q.strip().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_");
            published = published.and((root, query, cb) -> cb.like(cb.lower(root.get("name")), "%" + escaped + "%", '!'));
        }
        List<Filter> filters = new ArrayList<>();
        if (city != null && !city.isBlank()) filters.add(textFilter("city", city));
        if (category != null && !category.isBlank()) filters.add(textFilter("category", category));
        if (priceBelowMad != null) {
            filters.add(new Filter("priceBelowMad", "priceMad",
                    (root, query, cb) -> cb.lessThan(root.<BigDecimal>get("priceMad"), priceBelowMad)));
        }
        if (from != null) {
            filters.add(new Filter(startsAfter == null ? "dates" : "startTime", "startsAt",
                    dateFilter(from, to, startsAfter)));
        }

        Specification<Event> matches = published;
        Specification<Event> compatible = published;
        for (Filter filter : filters) {
            matches = matches.and(filter.matches());
            compatible = compatible.and(filter.matches().or(filter.missing()));
        }

        var page = repository.findAll(matches, PageRequest.of(0, size, Sort.by("id").descending()));
        List<String> unverified = new ArrayList<>();
        for (Filter filter : filters) {
            if (repository.exists(compatible.and(filter.missing()))) unverified.add(filter.key());
        }
        return new Result(page.getContent().stream().map(events::response).toList(), page.hasNext(), unverified);
    }

    private static Filter textFilter(String field, String value) {
        String normalized = value.strip().toLowerCase(Locale.ROOT);
        return new Filter(field, field, (root, query, cb) -> cb.equal(cb.lower(root.get(field)), normalized));
    }

    private static Specification<Event> dateFilter(LocalDate from, LocalDate to, LocalTime startsAfter) {
        return (root, query, cb) -> {
            var starts = root.<OffsetDateTime>get("startsAt");
            if (startsAfter == null) {
                return cb.and(cb.greaterThanOrEqualTo(starts, from.atStartOfDay(CATALOGUE_ZONE).toOffsetDateTime()),
                        cb.lessThan(starts, to.plusDays(1).atStartOfDay(CATALOGUE_ZONE).toOffsetDateTime()));
            }
            List<Predicate> days = new ArrayList<>();
            for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
                var lower = date.atTime(startsAfter).atZone(CATALOGUE_ZONE).toOffsetDateTime();
                var upper = date.plusDays(1).atStartOfDay(CATALOGUE_ZONE).toOffsetDateTime();
                days.add(cb.and(cb.greaterThan(starts, lower), cb.lessThan(starts, upper)));
            }
            return cb.or(days.toArray(Predicate[]::new));
        };
    }

    private record Filter(String key, String field, Specification<Event> matches) {
        Specification<Event> missing() { return (root, query, cb) -> cb.isNull(root.get(field)); }
    }

    public record Result(List<EventResponse> events, boolean hasMore, List<String> unverifiedCriteria) {}
}
