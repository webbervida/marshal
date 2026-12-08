package dev.marshal.metrics;

import java.util.List;

/** Nearest-rank percentiles: the smallest sample with at least p% of samples at or below it. */
final class Percentiles {

    private Percentiles() {}

    /** Computes the p-th percentile of the samples, or null for an empty sample. */
    static Double of(List<Double> samples, int p) {
        if (samples.isEmpty()) {
            return null;
        }
        List<Double> sorted = samples.stream().sorted().toList();
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return sorted.get(Math.max(rank, 1) - 1);
    }
}
