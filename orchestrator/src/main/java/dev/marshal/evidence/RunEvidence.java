package dev.marshal.evidence;

import dev.marshal.metrics.Metric;
import dev.marshal.metrics.RunHistory;
import dev.marshal.store.VerifyReport;
import java.util.List;

/** Everything the report shows about one run: its replayed history, chain verification and metrics. */
record RunEvidence(RunHistory history, VerifyReport chain, List<Metric> metrics) {

    RunEvidence {
        metrics = List.copyOf(metrics);
    }

    String runId() {
        return history.runId();
    }

    /** HTML id prefix for this run's sections; run ids are restricted to safe characters here. */
    String anchor() {
        return "run-" + runId().replaceAll("[^A-Za-z0-9_-]", "_");
    }
}
