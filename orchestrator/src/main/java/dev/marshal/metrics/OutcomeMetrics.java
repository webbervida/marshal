package dev.marshal.metrics;

import dev.marshal.engine.RunStatus;
import java.util.List;

/** Run success, with and without human rescue. */
final class OutcomeMetrics {

    private OutcomeMetrics() {}

    static List<Metric> of(List<RunHistory> runs) {
        List<RunOutcome> finished =
                runs.stream().map(RunOutcome::of).filter(RunOutcome::finished).toList();
        long succeeded =
                finished.stream().filter(o -> o.status() == RunStatus.SUCCEEDED).count();
        long unassisted = finished.stream()
                .filter(o -> o.status() == RunStatus.SUCCEEDED && !o.humanRescued())
                .count();
        String population = Population.of("finished runs (SUCCEEDED, FAILED, STOPPED_SAFE or NEEDS_HUMAN)", runs);
        return List.of(
                Metric.ratio(
                        "run.success_rate",
                        succeeded,
                        finished.size(),
                        "Share of finished runs whose replayed status is SUCCEEDED.",
                        population),
                Metric.ratio(
                        "run.success_rate_unassisted",
                        unassisted,
                        finished.size(),
                        "Share of finished runs that SUCCEEDED with no escalation resolved and no approval rejected by a human.",
                        population));
    }
}
