package dev.marshal.evidence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Formatting helpers for the report. */
final class Text {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern(
                    "yyyy-MM-dd HH:mm:ss.SSS 'UTC'", Locale.ROOT)
            .withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter CLOCK =
            DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(ZoneOffset.UTC);

    private Text() {}

    static String time(Instant t) {
        return t == null ? "" : TIME.format(t);
    }

    static String clock(Instant t) {
        return CLOCK.format(t);
    }

    /** At most {@code max} characters, with an ellipsis when cut. Line breaks become spaces. */
    static String excerpt(String s, int max) {
        if (s == null) {
            return "";
        }
        String flat = s.replaceAll("\\s+", " ").strip();
        return flat.length() <= max ? flat : flat.substring(0, max - 1) + "…";
    }

    static String shortHash(String hex) {
        return hex == null || hex.length() < 12 ? String.valueOf(hex) : hex.substring(0, 12);
    }

    static String usd(double v) {
        return String.format(Locale.ROOT, "$%.2f", v);
    }

    static String number(long v) {
        return String.format(Locale.ROOT, "%,d", v);
    }
}
