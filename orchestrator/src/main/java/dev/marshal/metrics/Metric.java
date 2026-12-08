package dev.marshal.metrics;

import java.util.Locale;

/**
 * One measured quantity.
 *
 * @param value null when undefined for the population (e.g. a rate with {@code n == 0})
 * @param definition one sentence saying exactly what is counted
 * @param population which runs, nodes, attempts or events the value is computed over
 * @param n the size of that population (the denominator for rates, the sample size for percentiles)
 */
public record Metric(String name, Double value, Unit unit, String definition, String population, long n) {

    public enum Unit {
        RATIO,
        COUNT,
        SECONDS,
        USD,
        TOKENS
    }

    static Metric ratio(String name, long numerator, long denominator, String definition, String population) {
        return new Metric(
                name,
                denominator == 0 ? null : (double) numerator / denominator,
                Unit.RATIO,
                definition,
                population,
                denominator);
    }

    static Metric count(String name, long value, String definition, String population, long n) {
        return new Metric(name, (double) value, Unit.COUNT, definition, population, n);
    }

    /** Human-readable value, e.g. {@code 66.7%}, {@code 1h 02m 03s}, {@code $0.56}, or {@code n/a}. */
    public String display() {
        if (value == null) {
            return "n/a";
        }
        return switch (unit) {
            case RATIO -> String.format(Locale.ROOT, "%.1f%%", value * 100);
            case COUNT, TOKENS -> String.format(Locale.ROOT, "%,d", Math.round(value));
            case SECONDS -> Durations.human(Math.round(value * 1000));
            case USD -> String.format(Locale.ROOT, "$%.2f", value);
        };
    }
}
