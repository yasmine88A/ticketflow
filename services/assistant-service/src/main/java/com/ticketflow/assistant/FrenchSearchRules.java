package com.ticketflow.assistant;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Locale;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

final class FrenchSearchRules {
    private static final int FRENCH = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern INTRO = Pattern.compile(
            "^(?:(?:je cherche|je veux trouver|je voudrais|recherche(?:r)?|trouve(?:-moi)?|montre-moi|affiche(?:-moi)?|quels|quelles)\\s+)?(?:(?:un|une|des|les)\\s+)?", FRENCH);
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:et\\s+)?(?:(?:(?:parmi (?:ceux[ -]l[àa]|ces r[ée]sultats)|dans ces r[ée]sultats))[, ]*|(?=lesquel))"
                    + "(?:lesquel(?:le)?s\\s+)?(?:(?:commencent|d[ée]butent)\\s+)?apr[èe]s\\s+(?<hour>[0-9]{1,2})(?:\\s*h(?:eures?)?\\s*|:)(?<minute>[0-9]{2})?$", FRENCH);
    private static final Pattern FILTERS = Pattern.compile(
            "^(?:(?<category>ateliers?|concerts?|spectacles?|conf[ée]rences?|expositions?|d[ée]monstrations?)\\s*)?"
                    + "(?:à\\s+(?<city>[\\p{L}][\\p{L} '’\\-]{0,99}?)\\s*)?"
                    + "(?:(?<weekend>ce week[ -]?end)|du (?<from>[0-9]{4}-[0-9]{2}-[0-9]{2}) au (?<to>[0-9]{4}-[0-9]{2}-[0-9]{2})"
                    + "|le (?<day>[0-9]{4}-[0-9]{2}-[0-9]{2}))?"
                    + "(?:[ ,]*(?:(?:à|pour)\\s+)?(?:moins de|sous(?: les)?|(?:avec un )?budget inf[ée]rieur [àa])\\s+(?<price>[0-9]{1,8}(?:[.,][0-9]{1,2})?)\\s*(?:DH|MAD|dirhams?))?"
                    + "(?:[ ,]*(?:qui commencent\\s+)?apr[èe]s\\s+(?<hour>[0-9]{1,2})(?:\\s*h(?:eures?)?\\s*|:)(?<minute>[0-9]{2})?)?$", FRENCH);
    private static final Pattern UNKNOWN_FILTER = Pattern.compile(
            "\\b(?:[àa]|avant|apr[èe]s|moins|plus|proche|accessible|gratuit(?:e|s)?|budget|ce|samedi|dimanche|vendredi|demain|dur[ée]e|DH|MAD|USD|EUR|places|pour|avec|sans)\\b|[€$?]", FRENCH);

    static SearchIntent interpret(String message) {
        String clean = message.strip().replaceFirst("[.!?\\s]+$", "");
        if (clean.isEmpty()) return literal("");
        var follow = FOLLOW_UP.matcher(clean);
        try {
            if (follow.matches()) {
                return new SearchIntent(null, null, null, null, null, null, null, time(follow), true, false);
            }
            if (clean.matches("(?iu)^(?:et\\s+)?(?:parmi|dans ces r[ée]sultats)\\b.*")) return SearchIntent.unsupportedRequest();
            String query = INTRO.matcher(clean).replaceFirst("");
            var match = FILTERS.matcher(query);
            if (match.matches() && !query.isBlank()) {
                String category = first(match, "category");
                String city = first(match, "city");
                // Do not turn an unparsed suffix into a longer city name.
                if (city != null && UNKNOWN_FILTER.matcher(city).find()) return SearchIntent.unsupportedRequest();
                String day = first(match, "day");
                String price = first(match, "price");
                return new SearchIntent(null, category == null ? null : category(category),
                        city != null && city.equalsIgnoreCase("Casa") ? "Casablanca" : city,
                        first(match, "weekend") == null ? null : SearchIntent.Period.THIS_WEEKEND,
                        date(day == null ? first(match, "from") : day),
                        date(day == null ? first(match, "to") : day),
                        price == null ? null : new BigDecimal(price.replace(',', '.')), time(match), false, false);
            }
            if (query.length() <= 100 && !UNKNOWN_FILTER.matcher(query).find()) return literal(query);
            return SearchIntent.unsupportedRequest();
        } catch (DateTimeException invalid) {
            return SearchIntent.unsupportedRequest();
        }
    }

    private static SearchIntent literal(String q) {
        return new SearchIntent(q, null, null, null, null, null, null, null, false, false);
    }

    private static LocalDate date(String value) { return value == null ? null : LocalDate.parse(value); }

    private static LocalTime time(MatchResult match) {
        String hour = first(match, "hour");
        String minute = first(match, "minute");
        return hour == null ? null : LocalTime.of(Integer.parseInt(hour), minute == null ? 0 : Integer.parseInt(minute));
    }

    private static String category(String word) {
        String normalized = word.toLowerCase(Locale.ROOT);
        if (normalized.endsWith("s")) normalized = normalized.substring(0, normalized.length() - 1);
        return Character.toUpperCase(normalized.charAt(0)) + normalized.substring(1);
    }

    private static String first(MatchResult match, String group) {
        String value = match.group(group);
        return value == null ? null : value.strip();
    }

    private FrenchSearchRules() {}
}
