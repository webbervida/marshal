package dev.marshal.metrics;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Parallelism actually achieved: how many execution attempts were running at once.
 *
 * @param max the highest number of simultaneously running execution attempts
 * @param overlaps the sorted, disjoint windows during which more than one was running
 */
public record Concurrency(int max, List<Window> overlaps) {

    public Concurrency {
        overlaps = List.copyOf(overlaps);
    }

    /** Windows touching at an instant do not overlap: an end at t is processed before a start at t. */
    public static Concurrency of(List<Window> running) {
        record Edge(Instant at, int delta) {}
        List<Edge> edges = new ArrayList<>();
        for (Window w : running) {
            edges.add(new Edge(w.from(), +1));
            edges.add(new Edge(w.to(), -1));
        }
        edges.sort(Comparator.comparing(Edge::at).thenComparingInt(Edge::delta));
        int level = 0;
        int max = 0;
        List<Window> overlaps = new ArrayList<>();
        Instant previous = null;
        for (Edge e : edges) {
            if (previous != null && level > 1 && e.at().isAfter(previous)) {
                overlaps.add(new Window(previous, e.at()));
            }
            level += e.delta();
            max = Math.max(max, level);
            previous = e.at();
        }
        return new Concurrency(max, Window.union(overlaps));
    }

    /** Total time during which more than one execution attempt was running. */
    public Duration parallel() {
        return Window.covered(overlaps);
    }
}
