package com.ticketflow.assistant;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.Map;

record SearchIntent(String q, String category, String city, Period period, LocalDate from, LocalDate to,
                    BigDecimal priceBelowMad, LocalTime startsAfter, boolean followUp, boolean unsupported) {
    enum Period { THIS_WEEKEND }

    static SearchIntent unsupportedRequest() {
        return new SearchIntent(null, null, null, null, null, null, null, null, false, true);
    }

    boolean matches(SearchIntent expected) {
        return expected != null && sameText(q, expected.q) && sameText(category, expected.category)
                && sameText(city, expected.city) && period == expected.period
                && java.util.Objects.equals(from, expected.from) && java.util.Objects.equals(to, expected.to)
                && samePrice(priceBelowMad, expected.priceBelowMad)
                && java.util.Objects.equals(startsAfter, expected.startsAfter)
                && followUp == expected.followUp && unsupported == expected.unsupported;
    }

    private static boolean sameText(String left, String right) {
        return left == null ? right == null : left.equalsIgnoreCase(right);
    }

    private static boolean samePrice(BigDecimal left, BigDecimal right) {
        return left == null ? right == null : right != null && left.compareTo(right) == 0;
    }

    record Criteria(String q, String category, String city, LocalDate from, LocalDate to,
                    BigDecimal priceBelowMad, LocalTime startsAfter) {
        Map<String, Object> toolArguments() {
            Map<String, Object> values = new LinkedHashMap<>();
            put(values, "q", q);
            put(values, "category", category);
            put(values, "city", city);
            put(values, "from", from == null ? null : from.toString());
            put(values, "to", to == null ? null : to.toString());
            put(values, "priceBelowMad", priceBelowMad);
            put(values, "startsAfter", startsAfter == null ? null : startsAfter.toString());
            return values;
        }

        private static void put(Map<String, Object> values, String field, Object value) {
            if (value != null) values.put(field, value);
        }
    }
}
