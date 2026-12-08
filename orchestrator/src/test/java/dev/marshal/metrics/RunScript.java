package dev.marshal.metrics;

import dev.marshal.engine.Budget;
import dev.marshal.engine.Command;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.RunState;
import dev.marshal.engine.Scheduler;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import dev.marshal.run.EventCodec;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.testing.MutableClock;
import dev.marshal.util.Json;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes a run's log the way the orchestrator does: each engine event is appended and folded, and
 * the commands it yields are recorded as {@code cmd.*} (deduplicated per process, as the
 * orchestrator does). {@link #crashAndResume()} forgets what was issued and re-issues in-flight work,
 * producing the duplicate commands a real resume leaves in the log. Time only moves via {@link #at}.
 */
final class RunScript {

    static final String RUN = "r1";
    static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    /**
     * A (agent, REQUIREMENTS) -> H (human, ARCHITECTURE_DESIGN, rework A once) -> G (gate, TESTING, no
     * rework); B (agent, DOCUMENTATION) runs in parallel with A and also feeds G.
     */
    static final GraphSpec GRAPH = new GraphSpec(
            "test",
            List.of(
                    node("A", Stage.REQUIREMENTS, NodeKind.AGENT, "analyst", List.of(), 3, 0, null),
                    node("B", Stage.DOCUMENTATION, NodeKind.AGENT, "writer", List.of(), 2, 0, null),
                    node("H", Stage.ARCHITECTURE_DESIGN, NodeKind.HUMAN, null, List.of("A"), 1, 1, "A"),
                    node("G", Stage.TESTING, NodeKind.GATE, null, List.of("H", "B"), 2, 0, null)),
            false);

    final MutableClock clock = new MutableClock(T0);
    final InMemoryEventLog log = new InMemoryEventLog(clock);
    private RunState state = RunState.create(RUN, GRAPH);
    private final Set<String> issued = new HashSet<>();

    static NodeSpec node(
            String id,
            Stage stage,
            NodeKind kind,
            String role,
            List<String> deps,
            int maxAttempts,
            int maxRework,
            String reworkOf) {
        return new NodeSpec(
                id,
                stage,
                kind,
                role,
                deps,
                JoinPolicy.ALL_SUCCEED,
                maxAttempts,
                maxRework,
                reworkOf,
                Duration.ofMinutes(30),
                Set.of(),
                "");
    }

    /** Move the clock to {@code seconds} after T0. */
    RunScript at(double seconds) {
        clock.advance(Duration.between(clock.instant(), T0.plusMillis(Math.round(seconds * 1000))));
        return this;
    }

    RunScript start() {
        return engine(new EngineEvent.RunStarted(GRAPH.hash(), Budget.unlimitedForTests()));
    }

    RunScript engine(EngineEvent e) {
        log.append(EventCodec.encode(RUN, "orchestrator", e));
        Scheduler.Step step = Scheduler.step(state, e);
        state = step.state();
        issue(step.commands());
        return this;
    }

    /** Records an engine event without folding it into this script's state (a duplicate the scheduler will ignore). */
    RunScript duplicate(EngineEvent e) {
        log.append(EventCodec.encode(RUN, "executor", e));
        return this;
    }

    RunScript started(String node, int attempt) {
        return engine(new EngineEvent.NodeStarted(node, attempt, dev.marshal.engine.Fallback.STANDARD));
    }

    RunScript succeeded(String node, int attempt) {
        return engine(new EngineEvent.NodeSucceeded(node, attempt, Map.of(), Set.of(), dev.marshal.engine.Usage.NONE));
    }

    RunScript failed(String node, int attempt, dev.marshal.engine.FailureKind kind) {
        return engine(
                new EngineEvent.NodeFailed(node, attempt, kind, null, "tests red", dev.marshal.engine.Usage.NONE));
    }

    RunScript audit(String type, String node, int attempt, Map<String, ?> payload) {
        log.append(NewEvent.of(RUN, "gateway", type, Json.tree(payload))
                .withNode(node)
                .withAttempt(attempt));
        return this;
    }

    RunScript agentAttempt(String node, int attempt, String role, long in, long out, long cache, double usd) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("role", role);
        p.put("requested_model", "claude-opus-5-5");
        p.put("models_used", List.of("claude-opus-5-5"));
        p.put("effort", "high");
        p.put("outcome", "FINISHED");
        p.put("turns", 3);
        p.put("tokens_in", in);
        p.put("tokens_out", out);
        p.put("cache_read", cache);
        p.put("list_price_usd", usd);
        p.put("seconds", 10);
        return audit("agent.attempt", node, attempt, p);
    }

    RunScript denial(String node, int attempt, int call, String rule, String path) {
        return audit(
                "gateway.call",
                node,
                attempt,
                Map.of(
                        "call",
                        call,
                        "tool",
                        "create_file",
                        "args",
                        Map.of("path", path),
                        "verdict",
                        "DENY",
                        "rule",
                        rule));
    }

    RunScript allowed(String node, int attempt, int call) {
        return audit(
                "gateway.call",
                node,
                attempt,
                Map.of("call", call, "tool", "read_file", "args", Map.of("path", "x"), "verdict", "ALLOW"));
    }

    RunScript compensated(String node, int attempt) {
        log.append(NewEvent.of(RUN, "orchestrator", "saga.compensated", Json.tree(Map.of("action", "discarded")))
                .withNode(node)
                .withAttempt(attempt));
        return engine(new EngineEvent.CompensationDone(node, attempt));
    }

    /** The process dies and restarts: issued-command memory is lost and in-flight work is re-issued. */
    RunScript crashAndResume() {
        issued.clear();
        log.append(NewEvent.of(
                RUN,
                "orchestrator",
                "run.resumed",
                Json.tree(Map.of("status", state.status().name()))));
        issue(Scheduler.resumeCommands(state));
        return this;
    }

    RunState state() {
        return state;
    }

    RunHistory history() {
        return RunHistory.replay(RUN, GRAPH, log.read(RUN));
    }

    private void issue(List<Command> commands) {
        for (Command c : commands) {
            if (!issued.add(c.key())) {
                continue;
            }
            log.append(NewEvent.of(
                    RUN,
                    "orchestrator",
                    "cmd." + c.getClass().getSimpleName(),
                    Json.tree(Map.of("key", c.key(), "command", Json.tree(c)))));
            if (c instanceof Command.FinishRun f) {
                log.append(NewEvent.of(
                        RUN,
                        "orchestrator",
                        "run.finished",
                        Json.tree(Map.of("status", f.status().name(), "reason", String.valueOf(f.reason())))));
            }
        }
    }
}
