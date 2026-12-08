package dev.marshal.graph;

import java.time.Duration;
import java.util.List;
import java.util.Set;

/**
 * One node of the static SDLC graph.
 *
 * @param reworkOf for a gate/join: the node to re-run with structured feedback when it fails
 *     (bounded by {@code maxRework}); null if failure escalates directly
 * @param reqs requirement IDs this node's output depends on; drives REQ-level re-planning
 */
public record NodeSpec(
        String id,
        Stage stage,
        NodeKind kind,
        String role,
        List<String> deps,
        JoinPolicy join,
        int maxAttempts,
        int maxRework,
        String reworkOf,
        Duration timeout,
        Set<String> reqs,
        String description) {

    public NodeSpec {
        deps = List.copyOf(deps);
        // Sorted, so the graph hash is identical in every JVM (Set.copyOf iteration order is randomized per JVM).
        reqs = java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(reqs));
        if (maxAttempts < 1) {
            throw new IllegalArgumentException(id + ": maxAttempts must be >= 1");
        }
        if (maxRework < 0) {
            throw new IllegalArgumentException(id + ": maxRework must be >= 0");
        }
    }
}
