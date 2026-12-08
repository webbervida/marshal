package dev.marshal.metrics;

import java.util.List;

/** Describes which runs a metric covers. */
final class Population {

    private Population() {}

    static String runs(List<RunHistory> runs) {
        List<String> ids = runs.stream().map(RunHistory::runId).toList();
        String base = ids.size() == 1 ? "run " + ids.getFirst() : ids.size() + " runs (" + String.join(", ", ids) + ")";
        List<String> partial = runs.stream()
                .filter(h -> h.replayError() != null)
                .map(h -> h.runId() + " replayed only to " + h.replayError().split(" \\(", 0)[0])
                .toList();
        return partial.isEmpty() ? base : base + " [INCOMPLETE: " + String.join("; ", partial) + "]";
    }

    /** {@code "<what> in <runs>"}. */
    static String of(String what, List<RunHistory> runs) {
        return what + " in " + runs(runs);
    }
}
