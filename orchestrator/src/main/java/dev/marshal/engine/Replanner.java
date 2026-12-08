package dev.marshal.engine;

import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.NodeSpec;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * REQ-level re-planning (ADR-002). Byte hashes of LLM output change on every run, so invalidation is
 * keyed on requirement IDs and org-context inputs instead: each node declares the REQs (and context
 * inputs such as {@code CTX:platform-catalog}) its output depends on; {@code *} means "the whole spec".
 *
 * <p>Stale = every node that declares a changed key, plus its downstream closure. Everything else that
 * already succeeded is reused. Pure: the result is recorded as a {@link EngineEvent.Replanned} event.
 */
public final class Replanner {

    public static final String WHOLE_SPEC = "*";

    private Replanner() {}

    /**
     * Computes which nodes a changed spec invalidates.
     *
     * @param before key -> normalized content hash (REQ ids and CTX inputs) as the run last saw them
     * @param after the same keys now
     */
    public static EngineEvent.Replanned plan(
            String cause,
            GraphSpec g,
            Map<String, String> before,
            Map<String, String> after,
            Map<String, NodeStatus> statuses) {
        Map<String, String> diff = new TreeMap<>();
        for (String k : before.keySet()) {
            if (!after.containsKey(k)) {
                diff.put(k, "removed");
            } else if (!after.get(k).equals(before.get(k))) {
                diff.put(k, "changed");
            }
        }
        for (String k : after.keySet()) {
            if (!before.containsKey(k)) {
                diff.put(k, "added");
            }
        }
        boolean specChanged = diff.keySet().stream().anyMatch(k -> !k.startsWith("CTX:"));
        Set<String> stale = new LinkedHashSet<>();
        for (String id : g.topologicalOrder()) {
            NodeSpec n = g.node(id);
            boolean declares = n.reqs().stream().anyMatch(diff::containsKey)
                    || (specChanged && n.reqs().contains(WHOLE_SPEC));
            if (declares) {
                stale.add(id);
                stale.addAll(g.downstreamClosure(id));
            }
        }
        Set<String> reused = new LinkedHashSet<>();
        for (String id : g.topologicalOrder()) {
            NodeStatus st = statuses.get(id);
            if (!stale.contains(id) && st != null && st.satisfied()) {
                reused.add(id);
            }
        }
        // Only nodes that have started at least once need invalidating; pending ones simply run later.
        Set<String> invalidated = new LinkedHashSet<>();
        for (String id : stale) {
            NodeStatus st = statuses.get(id);
            if (st != null && st != NodeStatus.PENDING) {
                invalidated.add(id);
            }
        }
        return new EngineEvent.Replanned(cause, invalidated, reused, diff);
    }
}
