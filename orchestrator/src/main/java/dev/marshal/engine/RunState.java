package dev.marshal.engine;

import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.NodeSpec;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The whole state of one run: a pure fold of its events through {@link Scheduler#step}. Instances
 * are treated as immutable by callers; the scheduler works on a {@link #copy()}.
 */
public final class RunState {

    final String runId;
    /** The graph as defined, with splice placeholders. */
    final GraphSpec baseGraph;
    /** Current task DAG per placeholder; the effective graph is the base with these spliced in. */
    final Map<String, List<NodeSpec>> splices;

    GraphSpec graph;
    RunStatus status;
    String reason;
    final Map<String, NodeState> nodes;
    /** Rework rounds consumed per gate; survives the gate's own version resets. */
    final Map<String, Integer> reworkUsed;
    /** Human guidance for a gate's next rework round (from resolving its escalation). */
    final Map<String, String> guidance;

    /** Consecutive transient failures per external dependency (circuit breaker). */
    final Map<String, Integer> breaker;

    Budget budget;
    Usage used;
    int retriesUsed;

    private RunState(String runId, GraphSpec graph) {
        this.runId = runId;
        this.baseGraph = graph;
        this.splices = new LinkedHashMap<>();
        this.graph = graph;
        this.status = RunStatus.RUNNING;
        this.reason = null;
        this.nodes = new LinkedHashMap<>();
        graph.topologicalOrder().forEach(n -> nodes.put(n, NodeState.initial()));
        this.reworkUsed = new HashMap<>();
        this.guidance = new HashMap<>();
        this.breaker = new HashMap<>();
        this.budget = Budget.unlimitedForTests();
        this.used = Usage.NONE;
    }

    public static RunState create(String runId, GraphSpec graph) {
        return new RunState(runId, graph);
    }

    RunState copy() {
        RunState c = new RunState(runId, baseGraph);
        c.graph = graph;
        c.splices.putAll(splices);
        c.nodes.clear();
        c.status = status;
        c.reason = reason;
        c.nodes.putAll(nodes);
        c.reworkUsed.putAll(reworkUsed);
        c.guidance.putAll(guidance);
        c.breaker.putAll(breaker);
        c.budget = budget;
        c.used = used;
        c.retriesUsed = retriesUsed;
        return c;
    }

    /** The effective graph if {@code tasks} replaced the current tasks of {@code placeholder}. */
    public GraphSpec previewSplice(String placeholder, List<NodeSpec> tasks) {
        Map<String, List<NodeSpec>> next = new LinkedHashMap<>(splices);
        next.put(placeholder, List.copyOf(tasks));
        return applySplices(next);
    }

    GraphSpec applySplices(Map<String, List<NodeSpec>> all) {
        GraphSpec g = baseGraph;
        for (var e : all.entrySet()) {
            g = g.splice(e.getKey(), e.getValue());
        }
        return g;
    }

    public String runId() {
        return runId;
    }

    public GraphSpec graph() {
        return graph;
    }

    public RunStatus status() {
        return status;
    }

    public String reason() {
        return reason;
    }

    public NodeState node(String id) {
        return nodes.get(id);
    }

    public Map<String, NodeState> nodes() {
        return Map.copyOf(nodes);
    }

    public Usage used() {
        return used;
    }

    public int retriesUsed() {
        return retriesUsed;
    }

    public int reworkUsed(String gate) {
        return reworkUsed.getOrDefault(gate, 0);
    }
}
