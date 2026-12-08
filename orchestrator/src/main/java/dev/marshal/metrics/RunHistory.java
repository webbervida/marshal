package dev.marshal.metrics;

import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.NodeState;
import dev.marshal.engine.NodeStatus;
import dev.marshal.engine.RunState;
import dev.marshal.engine.RunStatus;
import dev.marshal.engine.Scheduler;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import dev.marshal.run.EventCodec;
import dev.marshal.store.Event;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One run reconstructed from its event log: the scheduler's final state plus every node status span
 * and attempt. Built by {@link #replay}, which folds the log's {@code engine.*} records through
 * {@link Scheduler#step} exactly as {@code Orchestrator.rebuild} does, so {@link #state()} is the
 * state the orchestrator itself would rebuild, and a stale or duplicated result is ignored here for
 * the same reason the scheduler ignores it.
 *
 * <p>Audit records ({@code agent.attempt}, {@code gateway.call}, {@code gate.*} and so on) are not
 * folded. {@link #audit(String)} returns them with exact re-recordings removed: two records of the
 * same type, node and attempt with the same payload hash count once. Two sessions that genuinely ran
 * (different payloads) both count.
 *
 * @param nodes every node the run ever had, in graph order, including spliced tasks later replaced,
 *     with the stage they belong to
 * @param startedAt time of {@code engine.RunStarted}, or of the first event if there is none
 * @param horizon time of the last event
 * @param replayedTo open spans and in-progress attempts end here: the horizon, or the time of the
 *     event the scheduler rejected if replay failed
 * @param finishedAt time of the last {@code run.finished} if the run is finished now, else null
 *     (also null when replay failed: the final status is then unknown)
 * @param replayError null if every engine event folded; else which event the scheduler rejected and
 *     why. Folding stops there, so state, spans and attempts describe the run only up to that event,
 *     while {@link #events()} and {@link #audit} still cover the whole log.
 */
public record RunHistory(
        String runId,
        List<Event> events,
        RunState state,
        List<StatusSpan> spans,
        List<Attempt> attempts,
        Map<String, NodeSpec> nodes,
        Instant startedAt,
        Instant horizon,
        Instant replayedTo,
        Instant finishedAt,
        String replayError) {

    public RunHistory {
        events = List.copyOf(events);
        spans = List.copyOf(spans);
        attempts = List.copyOf(attempts);
        nodes = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
    }

    /** Statuses in which the run no longer progresses without new input. */
    private static final Set<RunStatus> FINISHED =
            Set.of(RunStatus.SUCCEEDED, RunStatus.FAILED, RunStatus.STOPPED_SAFE, RunStatus.NEEDS_HUMAN);

    /**
     * Folds a run's events into a history.
     *
     * @param graph the graph the run was started with (spliced task DAGs are recovered from the log)
     * @param events the run's events in seq order
     * @throws IllegalArgumentException if {@code events} is empty
     */
    public static RunHistory replay(String runId, GraphSpec graph, List<Event> events) {
        if (events.isEmpty()) {
            throw new IllegalArgumentException("run " + runId + " has no events");
        }
        Fold fold = new Fold(runId, graph);
        for (Event e : events) {
            if (!fold.apply(e)) {
                break;
            }
        }
        Instant replayedTo = fold.failedAt == null ? events.getLast().at() : fold.failedAt;
        List<StatusSpan> spans = fold.finish(replayedTo);
        Instant started = events.stream()
                .filter(e -> e.type().equals("engine.RunStarted"))
                .findFirst()
                .orElse(events.getFirst())
                .at();
        Instant finished = fold.error == null && FINISHED.contains(fold.state.status())
                ? events.stream()
                        .filter(e -> e.type().equals("run.finished"))
                        .reduce((a, b) -> b)
                        .map(Event::at)
                        .orElse(null)
                : null;
        Map<String, NodeSpec> catalog = catalog(graph, fold.spliced);
        List<Attempt> attempts = Attempts.derive(spans, events, catalog);
        return new RunHistory(
                runId,
                events,
                fold.state,
                spans,
                attempts,
                catalog,
                started,
                events.getLast().at(),
                replayedTo,
                finished,
                fold.error);
    }

    public boolean finished() {
        return finishedAt != null;
    }

    public RunStatus status() {
        return state.status();
    }

    /** The node's stage, or empty for a node the run never defined. */
    public Optional<Stage> stageOf(String node) {
        return Optional.ofNullable(nodes.get(node)).map(NodeSpec::stage);
    }

    /** Records of {@code type}, in log order, with exact re-recordings removed (see class doc). */
    public List<Event> audit(String type) {
        Set<String> seen = new HashSet<>();
        return events.stream()
                .filter(e -> e.type().equals(type))
                .filter(e -> seen.add(e.nodeId() + "\u0000" + e.attempt() + "\u0000" + e.payloadHash()))
                .toList();
    }

    /** The node and everything upstream of it in the run's effective graph; just the node if it left the graph. */
    public Set<String> selfAndUpstream(String node) {
        Set<String> out = new LinkedHashSet<>();
        out.add(node);
        if (state.graph().topologicalOrder().contains(node)) {
            out.addAll(state.graph().upstreamClosure(node));
        }
        return out;
    }

    private static Map<String, NodeSpec> catalog(GraphSpec graph, List<EngineEvent.TasksSpliced> spliced) {
        Map<String, NodeSpec> out = new LinkedHashMap<>();
        graph.topologicalOrder().forEach(id -> out.put(id, graph.node(id)));
        for (EngineEvent.TasksSpliced s : spliced) {
            NodeSpec placeholder = out.get(s.placeholder());
            for (NodeSpec t : s.tasks()) {
                Stage stage = placeholder == null ? t.stage() : placeholder.stage();
                out.put(
                        t.id(),
                        new NodeSpec(
                                t.id(),
                                stage,
                                t.kind(),
                                t.role(),
                                t.deps(),
                                t.join(),
                                t.maxAttempts(),
                                t.maxRework(),
                                t.reworkOf(),
                                t.timeout(),
                                t.reqs(),
                                t.description()));
            }
        }
        return out;
    }

    /**
     * Folds engine events and cuts a span every time a node's (status, attempt) pair changes. The
     * scheduler rejects an inconsistent log (e.g. a spliced graph whose hash does not match) by
     * throwing; the fold then records why and stops, rather than guess at the state.
     */
    private static final class Fold {
        private final Map<String, StatusSpan> open = new LinkedHashMap<>();
        private final List<StatusSpan> closed = new ArrayList<>();
        private final List<EngineEvent.TasksSpliced> spliced = new ArrayList<>();
        private RunState state;
        private String error;
        private Instant failedAt;

        Fold(String runId, GraphSpec graph) {
            this.state = RunState.create(runId, graph);
        }

        /** @return false if the scheduler rejected {@code e}; nothing after it can be folded */
        boolean apply(Event e) {
            Optional<EngineEvent> decoded;
            Scheduler.Step step;
            try {
                decoded = EventCodec.decode(e);
                if (decoded.isEmpty()) {
                    return true;
                }
                step = Scheduler.step(state, decoded.get());
            } catch (IllegalStateException | IllegalArgumentException | dev.marshal.graph.GraphException ex) {
                error = "seq " + e.seq() + " (" + e.type() + "): " + ex.getMessage();
                failedAt = e.at();
                return false;
            }
            EngineEvent engine = decoded.get();
            Map<String, NodeState> before = state.nodes();
            state = step.state();
            Map<String, NodeState> after = state.nodes();
            if (engine instanceof EngineEvent.TasksSpliced s) {
                spliced.add(s);
            }
            Set<String> ids = new LinkedHashSet<>(before.keySet());
            ids.addAll(after.keySet());
            for (String id : ids) {
                NodeState b = before.get(id);
                NodeState a = after.get(id);
                if (a != null && b != null && a.status() == b.status() && a.attempt() == b.attempt()) {
                    continue;
                }
                StatusSpan ending = open.remove(id);
                if (ending != null) {
                    closed.add(new StatusSpan(
                            id,
                            ending.attempt(),
                            ending.status(),
                            ending.from(),
                            e.at(),
                            ending.startSeq(),
                            e.seq(),
                            engine));
                }
                if (a != null && a.status() != NodeStatus.PENDING) {
                    open.put(id, new StatusSpan(id, a.attempt(), a.status(), e.at(), e.at(), e.seq(), 0, null));
                }
            }
            return true;
        }

        /** Closed spans plus the still-open ones, which are extended to {@code until}. */
        List<StatusSpan> finish(Instant until) {
            List<StatusSpan> all = new ArrayList<>(closed);
            open.values()
                    .forEach(s -> all.add(
                            new StatusSpan(s.node(), s.attempt(), s.status(), s.from(), until, s.startSeq(), 0, null)));
            all.sort(Comparator.comparingLong(StatusSpan::startSeq).thenComparing(StatusSpan::node));
            return all;
        }
    }
}
