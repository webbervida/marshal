package dev.marshal.metrics;

import java.util.ArrayList;
import java.util.List;

/**
 * Every metric for a set of runs, computed only from their event logs. Each run gets its own scope;
 * with more than one run, an {@code all runs} scope pools them.
 */
public record MetricsReport(List<RunOutcome> runs, List<Scope> scopes) {

    public MetricsReport {
        runs = List.copyOf(runs);
        scopes = List.copyOf(scopes);
    }

    public record Scope(String name, List<Metric> metrics) {
        public Scope {
            metrics = List.copyOf(metrics);
        }
    }

    public static MetricsReport of(List<RunHistory> histories) {
        if (histories.isEmpty()) {
            throw new IllegalArgumentException("no runs");
        }
        List<Scope> scopes = new ArrayList<>();
        histories.forEach(h -> scopes.add(new Scope(h.runId(), compute(List.of(h)))));
        if (histories.size() > 1) {
            scopes.add(new Scope("all runs", compute(histories)));
        }
        return new MetricsReport(histories.stream().map(RunOutcome::of).toList(), scopes);
    }

    /** All metric families over one population of runs. */
    public static List<Metric> compute(List<RunHistory> runs) {
        List<Metric> out = new ArrayList<>();
        out.addAll(OutcomeMetrics.of(runs));
        out.addAll(ReliabilityMetrics.of(runs));
        out.addAll(TimingMetrics.of(runs));
        out.addAll(GovernanceMetrics.of(runs));
        out.addAll(CostMetrics.of(runs));
        return out;
    }
}
