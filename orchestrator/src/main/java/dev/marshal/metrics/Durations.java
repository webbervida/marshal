package dev.marshal.metrics;

import java.time.Duration;
import java.util.Locale;

/** Formats and converts durations for reports. */
public final class Durations {

    private Durations() {}

    /** {@code 850ms}, {@code 12.4s}, {@code 3m 05s}, {@code 2h 01m 00s}. */
    public static String human(long millis) {
        if (millis < 1000) {
            return millis + "ms";
        }
        if (millis < 60_000) {
            return String.format(Locale.ROOT, "%.1fs", millis / 1000.0);
        }
        long s = millis / 1000;
        if (s < 3600) {
            return String.format(Locale.ROOT, "%dm %02ds", s / 60, s % 60);
        }
        return String.format(Locale.ROOT, "%dh %02dm %02ds", s / 3600, (s % 3600) / 60, s % 60);
    }

    public static String human(Duration d) {
        return human(d.toMillis());
    }

    static double seconds(Duration d) {
        return d.toMillis() / 1000.0;
    }
}
