package dev.marshal.metrics;

import dev.marshal.graph.GraphSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The chain of nodes that actually determined how long the run took. Each node is represented by its
 * last attempt (execution or approval wait). Starting from the node that finished last, the walk
 * repeatedly steps to the dependency that finished last before the node started, i.e. the one the
 * node was actually waiting for, until it reaches a node with no attempted dependency.
 *
 * @param length from the first step's start to the last step's end
 */
public record CriticalPath(List<Attempt> steps, Duration length) {

    public CriticalPath {
        steps = List.copyOf(steps);
    }

    public static CriticalPath of(RunHistory h) {
        Map<String, Attempt> last = new LinkedHashMap<>();
        for (Attempt a : h.attempts()) {
            last.merge(a.node(), a, (x, y) -> y.attempt() >= x.attempt() ? y : x);
        }
        GraphSpec graph = h.state().graph();
        last.keySet().retainAll(graph.topologicalOrder());
        if (last.isEmpty()) {
            return new CriticalPath(List.of(), Duration.ZERO);
        }
        List<String> order = graph.topologicalOrder();
        Comparator<Attempt> byEnd = Comparator.comparing(Attempt::end).thenComparingInt(a -> order.indexOf(a.node()));
        List<Attempt> path = new ArrayList<>();
        Attempt current = last.values().stream().max(byEnd).orElseThrow();
        while (current != null) {
            path.add(current);
            current = gatingDependency(graph, last, current, byEnd).orElse(null);
        }
        Collections.reverse(path);
        return new CriticalPath(
                path, Duration.between(path.getFirst().start(), path.getLast().end()));
    }

    private static Optional<Attempt> gatingDependency(
            GraphSpec graph, Map<String, Attempt> last, Attempt node, Comparator<Attempt> byEnd) {
        List<Attempt> deps = graph.node(node.node()).deps().stream()
                .filter(last::containsKey)
                .map(last::get)
                .toList();
        Instant start = node.start();
        Optional<Attempt> before =
                deps.stream().filter(d -> !d.end().isAfter(start)).max(byEnd);
        return before.isPresent() ? before : deps.stream().max(byEnd);
    }
}
