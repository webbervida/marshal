package dev.marshal.graph;

import dev.marshal.util.Hashing;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A validated, immutable SDLC graph. Construction fails if the graph is not a DAG, references an
 * unknown node, leaves a stage empty, or has a rework edge that does not point upstream.
 */
public final class GraphSpec {

    private final String name;
    private final Map<String, NodeSpec> nodes;
    private final Map<String, List<String>> downstream;
    private final List<String> topo;
    private final String hash;
    private final boolean requireAllStages;

    public GraphSpec(String name, List<NodeSpec> specs) {
        this(name, specs, true);
    }

    /**
     * @param requireAllStages false only for measurement graphs (the single-agent baseline), which
     *     deliberately are not an SDLC
     */
    public GraphSpec(String name, List<NodeSpec> specs, boolean requireAllStages) {
        this.name = name;
        this.requireAllStages = requireAllStages;
        Map<String, NodeSpec> m = new LinkedHashMap<>();
        for (NodeSpec n : specs) {
            if (m.put(n.id(), n) != null) {
                throw new GraphException("duplicate node id " + n.id());
            }
        }
        this.nodes = Map.copyOf(m);
        Map<String, List<String>> down = new LinkedHashMap<>();
        specs.forEach(n -> down.put(n.id(), new ArrayList<>()));
        for (NodeSpec n : specs) {
            for (String d : n.deps()) {
                if (!m.containsKey(d)) {
                    throw new GraphException(n.id() + " depends on unknown node " + d);
                }
                down.get(d).add(n.id());
            }
        }
        down.replaceAll((k, v) -> List.copyOf(v));
        this.downstream = Map.copyOf(down);
        this.topo = topoSort(specs);
        for (NodeSpec n : specs) {
            if (n.reworkOf() != null && !upstreamClosure(n.id()).contains(n.reworkOf())) {
                throw new GraphException(n.id() + ": rework target " + n.reworkOf() + " is not upstream");
            }
        }
        for (Stage s : requireAllStages ? Stage.values() : new Stage[0]) {
            if (specs.stream().noneMatch(n -> n.stage() == s)) {
                throw new GraphException("stage " + s + " has no nodes");
            }
        }
        this.hash = Hashing.canonical(Map.of("name", name, "nodes", specs));
    }

    private List<String> topoSort(List<NodeSpec> specs) {
        Map<String, Integer> indeg = new LinkedHashMap<>();
        specs.forEach(n -> indeg.put(n.id(), n.deps().size()));
        Deque<String> ready = new ArrayDeque<>();
        indeg.forEach((k, v) -> {
            if (v == 0) {
                ready.add(k);
            }
        });
        List<String> order = new ArrayList<>();
        while (!ready.isEmpty()) {
            String id = ready.poll();
            order.add(id);
            for (String d : downstream.get(id)) {
                if (indeg.merge(d, -1, Integer::sum) == 0) {
                    ready.add(d);
                }
            }
        }
        if (order.size() != specs.size()) {
            throw new GraphException("graph has a cycle; loops are expressed as bounded rework, not edges");
        }
        return List.copyOf(order);
    }

    /**
     * Replace a placeholder node with a validated task DAG. Tasks with no in-DAG dependencies inherit
     * the placeholder's dependencies; every node that depended on the placeholder now depends on all
     * task sinks. The result is validated like any graph, so an invalid plan is rejected whole.
     */
    public GraphSpec splice(String placeholder, List<NodeSpec> tasks) {
        NodeSpec ph = node(placeholder);
        Set<String> taskIds = new LinkedHashSet<>();
        tasks.forEach(t -> taskIds.add(t.id()));
        Set<String> referenced = new LinkedHashSet<>();
        tasks.forEach(t -> referenced.addAll(t.deps()));
        for (String r : referenced) {
            if (!taskIds.contains(r)) {
                throw new GraphException("task depends on " + r + ", which is outside the proposed task DAG");
            }
        }
        List<String> sinks = tasks.stream()
                .map(NodeSpec::id)
                .filter(id -> !referenced.contains(id))
                .toList();
        if (sinks.size() != 1) {
            // Single writer (design rule 5): tasks share one workspace, so they must end in one sink.
            // Rework from the testing join goes to that sink; the workspace is cumulative.
            throw new GraphException("task DAG must have exactly one sink, found " + sinks);
        }
        // Single writer also means one task at a time: the tasks must form a chain (one source, each task depends on
        // at most one other, and no task is depended on twice). A diamond would run two implementers at once.
        long sources = tasks.stream().filter(t -> t.deps().isEmpty()).count();
        boolean fanIn = tasks.stream().anyMatch(t -> t.deps().size() > 1);
        boolean fanOut = tasks.stream()
                .flatMap(t -> t.deps().stream())
                .collect(java.util.stream.Collectors.groupingBy(d -> d, java.util.stream.Collectors.counting()))
                .values()
                .stream()
                .anyMatch(c -> c > 1);
        if (sources != 1 || fanIn || fanOut) {
            throw new GraphException("implementation tasks must form a chain (one at a time on the shared workspace)");
        }
        List<NodeSpec> out = new ArrayList<>();
        for (String id : topo) {
            if (id.equals(placeholder)) {
                for (NodeSpec t : tasks) {
                    List<String> deps = t.deps().isEmpty() ? ph.deps() : t.deps();
                    out.add(new NodeSpec(
                            t.id(),
                            ph.stage(),
                            t.kind(),
                            t.role(),
                            deps,
                            t.join(),
                            t.maxAttempts(),
                            t.maxRework(),
                            t.reworkOf(),
                            t.timeout(),
                            t.reqs(),
                            t.description()));
                }
                continue;
            }
            NodeSpec n = nodes.get(id);
            if (n.deps().contains(placeholder)) {
                List<String> deps = new ArrayList<>(n.deps());
                deps.remove(placeholder);
                deps.addAll(sinks);
                String rework = placeholder.equals(n.reworkOf()) ? sinks.get(0) : n.reworkOf();
                n = new NodeSpec(
                        n.id(),
                        n.stage(),
                        n.kind(),
                        n.role(),
                        deps,
                        n.join(),
                        n.maxAttempts(),
                        n.maxRework(),
                        rework,
                        n.timeout(),
                        n.reqs(),
                        n.description());
            } else if (placeholder.equals(n.reworkOf())) {
                n = new NodeSpec(
                        n.id(),
                        n.stage(),
                        n.kind(),
                        n.role(),
                        n.deps(),
                        n.join(),
                        n.maxAttempts(),
                        n.maxRework(),
                        sinks.get(0),
                        n.timeout(),
                        n.reqs(),
                        n.description());
            }
            out.add(n);
        }
        return new GraphSpec(name, out, requireAllStages);
    }

    public String name() {
        return name;
    }

    public NodeSpec node(String id) {
        NodeSpec n = nodes.get(id);
        if (n == null) {
            throw new GraphException("unknown node " + id);
        }
        return n;
    }

    public List<String> topologicalOrder() {
        return topo;
    }

    public List<String> downstreamOf(String id) {
        return downstream.get(id);
    }

    /** Every node reachable downstream of {@code id}, excluding {@code id}. */
    public Set<String> downstreamClosure(String id) {
        Set<String> out = new LinkedHashSet<>();
        Deque<String> q = new ArrayDeque<>(downstream.get(id));
        while (!q.isEmpty()) {
            String n = q.poll();
            if (out.add(n)) {
                q.addAll(downstream.get(n));
            }
        }
        return out;
    }

    /** Every node upstream of {@code id}, excluding {@code id}. */
    public Set<String> upstreamClosure(String id) {
        Set<String> out = new LinkedHashSet<>();
        Deque<String> q = new ArrayDeque<>(node(id).deps());
        while (!q.isEmpty()) {
            String n = q.poll();
            if (out.add(n)) {
                q.addAll(node(n).deps());
            }
        }
        return out;
    }

    /** Canonical hash of the graph definition; bound into every signed approval. */
    public String hash() {
        return hash;
    }

    public int size() {
        return nodes.size();
    }
}
