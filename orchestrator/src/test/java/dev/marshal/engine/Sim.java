package dev.marshal.engine;

import dev.marshal.engine.Command.CancelNode;
import dev.marshal.engine.Command.Compensate;
import dev.marshal.engine.Command.Escalate;
import dev.marshal.engine.Command.FinishRun;
import dev.marshal.engine.Command.RequestApproval;
import dev.marshal.engine.Command.ScheduleRetry;
import dev.marshal.engine.Command.StartNode;
import dev.marshal.engine.EngineEvent.ApprovalGranted;
import dev.marshal.engine.EngineEvent.CompensationDone;
import dev.marshal.engine.EngineEvent.NodeFailed;
import dev.marshal.engine.EngineEvent.NodeSucceeded;
import dev.marshal.engine.EngineEvent.RetryTimerFired;
import dev.marshal.engine.EngineEvent.RunStarted;
import dev.marshal.graph.GraphSpec;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Deterministic simulator: folds events through {@link Scheduler#step} and answers commands with a
 * scripted executor. Commands are processed FIFO, so everything a single step issues is "in flight
 * together", which is how tests observe parallelism.
 */
final class Sim {

    /** What the scripted executor answers to a StartNode; null = leave it running (no answer yet). */
    interface Script extends Function<StartNode, EngineEvent> {}

    final List<EngineEvent> events = new ArrayList<>();
    final List<List<Command>> stepCommands = new ArrayList<>();
    final Deque<Command> queue = new ArrayDeque<>();
    final Map<String, Integer> startCount = new HashMap<>();
    final Map<String, Integer> compensations = new HashMap<>();
    final Set<String> executedKeys = new HashSet<>();
    final List<Escalate> escalations = new ArrayList<>();
    final List<CancelNode> cancels = new ArrayList<>();
    RunState state;
    Script script = c -> success(c);
    boolean autoApprove = true;
    Map<String, String> skipOnSuccess = new HashMap<>();
    /** Extra events the 'orchestrator' appends right after a node succeeds (e.g. a validated splice). */
    Map<String, Function<RunState, EngineEvent>> afterSuccess = new HashMap<>();

    Sim(GraphSpec graph) {
        state = RunState.create("run-1", graph);
    }

    static NodeSucceeded success(StartNode c) {
        return new NodeSucceeded(
                c.node(), c.attempt(), Map.of("out", c.node() + "#" + c.attempt()), Set.of(), Usage.NONE);
    }

    static NodeFailed failure(StartNode c, FailureKind kind, String feedback) {
        return new NodeFailed(
                c.node(), c.attempt(), kind, kind == FailureKind.TRANSIENT ? "llm" : null, feedback, Usage.NONE);
    }

    Sim start(Budget budget) {
        apply(new RunStarted(state.graph().hash(), budget));
        return this;
    }

    void apply(EngineEvent e) {
        events.add(e);
        Scheduler.Step s = Scheduler.step(state, e);
        state = s.state();
        stepCommands.add(s.commands());
        queue.addAll(s.commands());
    }

    /** Process queued commands until quiet or {@code maxSteps}. */
    Sim drain(int maxSteps) {
        int n = 0;
        while (!queue.isEmpty() && n++ < maxSteps) {
            Command c = queue.poll();
            if (!executedKeys.add(c.key()) && !(c instanceof CancelNode)) {
                continue; // idempotency: never execute the same effect twice
            }
            switch (c) {
                case StartNode s -> {
                    startCount.merge(s.node(), 1, Integer::sum);
                    EngineEvent r = script.apply(s);
                    if (r instanceof NodeSucceeded ok && skipOnSuccess.containsKey(s.node())) {
                        r = new NodeSucceeded(
                                ok.node(), ok.attempt(), ok.outputs(), Set.of(skipOnSuccess.get(s.node())), ok.usage());
                    }
                    if (r != null) {
                        apply(r);
                        if (r instanceof NodeSucceeded
                                && afterSuccess.containsKey(s.node())
                                && state.node(s.node()).status() == NodeStatus.SUCCEEDED) {
                            apply(afterSuccess.get(s.node()).apply(state));
                        }
                    }
                }
                case ScheduleRetry r -> apply(new RetryTimerFired(r.node(), r.attempt()));
                case RequestApproval a -> {
                    if (autoApprove) {
                        apply(new ApprovalGranted(a.node(), "req-" + a.node() + "-" + a.attempt(), "human:will"));
                    }
                }
                case Compensate k -> {
                    compensations.merge(k.node(), 1, Integer::sum);
                    apply(new CompensationDone(k.node(), k.attempt()));
                }
                case CancelNode k -> cancels.add(k);
                case Escalate e -> escalations.add(e);
                case FinishRun f -> {}
            }
        }
        return this;
    }

    /** Commands issued by the step that applied the first event matching the predicate. */
    List<Command> commandsAfter(java.util.function.Predicate<EngineEvent> p) {
        for (int i = 0; i < events.size(); i++) {
            if (p.test(events.get(i))) {
                return stepCommands.get(i);
            }
        }
        throw new AssertionError("no such event");
    }

    static List<String> started(List<Command> cmds) {
        return cmds.stream()
                .filter(c -> c instanceof StartNode)
                .map(c -> ((StartNode) c).node())
                .toList();
    }
}
