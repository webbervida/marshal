package dev.marshal.engine;

import dev.marshal.engine.Command.CancelNode;
import dev.marshal.engine.Command.Compensate;
import dev.marshal.engine.Command.Escalate;
import dev.marshal.engine.Command.FinishRun;
import dev.marshal.engine.Command.RequestApproval;
import dev.marshal.engine.Command.ScheduleRetry;
import dev.marshal.engine.Command.StartNode;
import dev.marshal.engine.EngineEvent.ApprovalExpired;
import dev.marshal.engine.EngineEvent.ApprovalGranted;
import dev.marshal.engine.EngineEvent.ApprovalRejected;
import dev.marshal.engine.EngineEvent.CompensationDone;
import dev.marshal.engine.EngineEvent.CompensationFailed;
import dev.marshal.engine.EngineEvent.EscalationResolved;
import dev.marshal.engine.EngineEvent.NodeFailed;
import dev.marshal.engine.EngineEvent.NodeStarted;
import dev.marshal.engine.EngineEvent.NodeSucceeded;
import dev.marshal.engine.EngineEvent.Replanned;
import dev.marshal.engine.EngineEvent.ResumeRequested;
import dev.marshal.engine.EngineEvent.RetryTimerFired;
import dev.marshal.engine.EngineEvent.RunStarted;
import dev.marshal.engine.EngineEvent.StopRequested;
import dev.marshal.engine.EngineEvent.TasksSpliced;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.util.Hashing;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The orchestrator's brain, as a pure function: {@code (state, event) -> (state', commands)}.
 *
 * <p>No I/O, no clock, no randomness: retry jitter is derived from a hash of the idempotency key.
 * The same event sequence therefore always yields the same states and commands, which is what makes
 * crash-resume, replay and simulation possible. Agents never call this; they only produce the
 * artifacts that executors turn into events.
 */
public final class Scheduler {

    /** Consecutive transient failures of one dependency that open its circuit breaker. */
    static final int BREAKER_THRESHOLD = 3;

    static final Duration BACKOFF_BASE = Duration.ofSeconds(2);
    static final Duration BACKOFF_CAP = Duration.ofSeconds(60);

    public record Step(RunState state, List<Command> commands) {}

    private Scheduler() {}

    public static Step step(RunState current, EngineEvent event) {
        RunState s = current.copy();
        List<Command> out = new ArrayList<>();
        switch (event) {
            case RunStarted e -> {
                s.budget = e.budget();
                s.status = RunStatus.RUNNING;
            }
            case NodeStarted e -> {
                // Audit record of the executor picking the command up; state already moved on StartNode.
            }
            case NodeSucceeded e -> onSuccess(s, e, out);
            case NodeFailed e -> onFailure(s, e, out);
            case CompensationDone e -> onCompensated(s, e, out);
            case CompensationFailed e -> onCompensationFailed(s, e, out);
            case RetryTimerFired e -> onRetryTimer(s, e, out);
            case ApprovalGranted e -> {
                NodeState n = s.nodes.get(e.node());
                if (n != null && n.status() == NodeStatus.AWAITING_APPROVAL) {
                    s.nodes.put(e.node(), n.succeeded(n.outputs()));
                }
            }
            case ApprovalRejected e -> onRejected(s, e, out);
            case ApprovalExpired e -> {
                NodeState n = s.nodes.get(e.node());
                if (n != null && n.status() == NodeStatus.AWAITING_APPROVAL) {
                    requestStop(s, "approval timed out at " + e.node() + " (fail closed)", out);
                }
            }
            case EscalationResolved e -> onEscalationResolved(s, e, out);
            case StopRequested e -> requestStop(s, e.reason(), out);
            case ResumeRequested e -> onResume(s);
            case Replanned e -> onReplanned(s, e, out);
            case TasksSpliced e -> onSpliced(s, e);
        }
        schedule(s, out);
        return new Step(s, List.copyOf(out));
    }

    /**
     * Commands to re-issue after a crash: every node the log says is in flight. Executors dedupe by
     * idempotency key, so an effect whose result was already recorded is not repeated.
     */
    public static List<Command> resumeCommands(RunState s) {
        List<Command> out = new ArrayList<>();
        for (String id : s.graph.topologicalOrder()) {
            NodeState n = s.nodes.get(id);
            switch (n.status()) {
                case RUNNING -> out.add(new StartNode(s.runId, id, n.attempt(), n.level(), n.feedback()));
                case COMPENSATING -> out.add(new Compensate(s.runId, id, n.attempt()));
                case AWAITING_APPROVAL -> out.add(new RequestApproval(s.runId, id, n.attempt(), s.graph.hash()));
                case RETRY_WAIT -> out.add(new ScheduleRetry(s.runId, id, n.attempt(), Duration.ZERO));
                default -> {}
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ event handlers

    private static boolean isCurrent(RunState s, String node, int attempt, NodeStatus expected) {
        NodeState n = s.nodes.get(node);
        return n != null && n.attempt() == attempt && n.status() == expected;
    }

    private static void onSuccess(RunState s, NodeSucceeded e, List<Command> out) {
        s.used = s.used.plus(e.usage());
        if (!isCurrent(s, e.node(), e.attempt(), NodeStatus.RUNNING)) {
            return; // stale: a cancelled or superseded attempt reported late
        }
        s.nodes.put(e.node(), s.nodes.get(e.node()).succeeded(e.outputs()));
        s.breaker.clear();
        for (String skip : e.skip()) {
            NodeState n = s.nodes.get(skip);
            if (n != null && n.status() == NodeStatus.PENDING) {
                s.nodes.put(skip, n.to(NodeStatus.SKIPPED));
            }
        }
        checkBudget(s, out);
    }

    private static void onFailure(RunState s, NodeFailed e, List<Command> out) {
        s.used = s.used.plus(e.usage());
        if (!isCurrent(s, e.node(), e.attempt(), NodeStatus.RUNNING)) {
            return;
        }
        NodeSpec spec = s.graph.node(e.node());
        NodeState n = s.nodes.get(e.node()).failed(e.kind(), e.feedback());
        if (e.kind() == FailureKind.TRANSIENT && e.dependency() != null) {
            int count = s.breaker.merge(e.dependency(), 1, Integer::sum);
            if (count >= BREAKER_THRESHOLD) {
                s.nodes.put(e.node(), n);
                requestStop(
                        s,
                        "circuit breaker open for " + e.dependency() + " after " + count + " consecutive failures",
                        out);
                return;
            }
        }
        if (e.kind() == FailureKind.BUDGET) {
            s.nodes.put(e.node(), n);
            requestStop(s, "budget exhausted at " + e.node(), out);
            return;
        }
        if (spec.kind() == NodeKind.AGENT) {
            // Saga: restore the pre-attempt checkpoint before deciding what happens next.
            s.nodes.put(e.node(), n.to(NodeStatus.COMPENSATING));
            out.add(new Compensate(s.runId, e.node(), e.attempt()));
            return;
        }
        if (e.kind() == FailureKind.TRANSIENT || e.kind() == FailureKind.UNKNOWN) {
            // The gate itself broke (infrastructure, executor error): retry the gate; never blame the code under test.
            if (n.attemptsThisVersion() < spec.maxAttempts() && s.retriesUsed < s.budget.maxRetries()) {
                s.retriesUsed++;
                NodeState waiting = n.to(NodeStatus.FAILED).to(NodeStatus.PENDING);
                s.nodes.put(
                        e.node(),
                        new NodeState(
                                NodeStatus.PENDING,
                                waiting.attempt(),
                                waiting.attemptsThisVersion(),
                                waiting.version(),
                                waiting.level(),
                                e.feedback(),
                                e.kind(),
                                waiting.outputs()));
                return;
            }
            s.nodes.put(e.node(), n.to(NodeStatus.FAILED));
            escalateFailed(s, e.node(), "gate could not run: " + e.feedback(), out);
            return;
        }
        s.nodes.put(e.node(), n.to(NodeStatus.FAILED));
        if (e.kind() == FailureKind.POLICY) {
            // Only an approval can clear it; reworking the code cannot.
            escalateFailed(s, e.node(), "needs a human approval (rework cannot clear it): " + e.feedback(), out);
            return;
        }
        afterGateFailure(s, spec, e.feedback(), out);
        checkBudget(s, out);
    }

    private static void onCompensated(RunState s, CompensationDone e, List<Command> out) {
        if (!isCurrent(s, e.node(), e.attempt(), NodeStatus.COMPENSATING)) {
            return;
        }
        if (s.status == RunStatus.STOPPING) {
            s.nodes.put(e.node(), s.nodes.get(e.node()).to(NodeStatus.STOPPED_SAFE));
            return;
        }
        decideAgentRetry(s, e.node(), out);
        checkBudget(s, out);
    }

    private static void onCompensationFailed(RunState s, CompensationFailed e, List<Command> out) {
        if (!isCurrent(s, e.node(), e.attempt(), NodeStatus.COMPENSATING)) {
            return;
        }
        s.nodes.put(e.node(), s.nodes.get(e.node()).to(NodeStatus.FAILED));
        cancelActive(s, "compensation failed at " + e.node(), out);
        s.status = RunStatus.NEEDS_HUMAN;
        s.reason = "compensation failed at " + e.node() + ": " + e.reason();
        out.add(new FinishRun(s.runId, RunStatus.NEEDS_HUMAN, s.reason));
    }

    private static void onRetryTimer(RunState s, RetryTimerFired e, List<Command> out) {
        if (s.status != RunStatus.RUNNING || !isCurrent(s, e.node(), e.attempt(), NodeStatus.RETRY_WAIT)) {
            return;
        }
        NodeState n = s.nodes.get(e.node()).started();
        s.nodes.put(e.node(), n);
        out.add(new StartNode(s.runId, e.node(), n.attempt(), n.level(), n.feedback()));
    }

    private static void onRejected(RunState s, ApprovalRejected e, List<Command> out) {
        NodeState n = s.nodes.get(e.node());
        if (n == null || n.status() != NodeStatus.AWAITING_APPROVAL) {
            return;
        }
        s.nodes.put(e.node(), n.failed(FailureKind.PERMANENT, e.reason()).to(NodeStatus.FAILED));
        afterGateFailure(s, s.graph.node(e.node()), "Rejected by " + e.principal() + ": " + e.reason(), out);
    }

    private static void onEscalationResolved(RunState s, EscalationResolved e, List<Command> out) {
        NodeState n = s.nodes.get(e.node());
        if (n == null || n.status() != NodeStatus.ESCALATED) {
            return;
        }
        if (e.retry()) {
            String fb = e.note() == null || e.note().isBlank() ? n.feedback() : "Human guidance: " + e.note();
            s.nodes.put(e.node(), n.newVersion(Fallback.WITH_FEEDBACK, fb));
            NodeSpec spec = s.graph.node(e.node());
            if (spec.reworkOf() != null && s.reworkUsed.getOrDefault(e.node(), 0) > 0) {
                // Retrying an escalated gate grants one more rework round; the guidance goes to the reworked node.
                s.reworkUsed.merge(e.node(), -1, Integer::sum);
                if (e.note() != null && !e.note().isBlank()) {
                    s.guidance.put(e.node(), e.note());
                }
            }
            if (s.status == RunStatus.AWAITING_HUMAN || s.status == RunStatus.NEEDS_HUMAN) {
                s.status = RunStatus.RUNNING;
                s.reason = null;
            }
        } else {
            requestStop(s, "stopped by " + e.principal() + " at escalation of " + e.node(), out);
        }
    }

    private static void onResume(RunState s) {
        if (s.status != RunStatus.STOPPED_SAFE) {
            return;
        }
        s.status = RunStatus.RUNNING;
        s.reason = null;
        s.breaker.clear();
        for (var entry : List.copyOf(s.nodes.entrySet())) {
            if (entry.getValue().status() == NodeStatus.STOPPED_SAFE) {
                s.nodes.put(entry.getKey(), entry.getValue().to(NodeStatus.PENDING));
            }
        }
    }

    private static void onReplanned(RunState s, Replanned e, List<Command> out) {
        if (s.status == RunStatus.SUCCEEDED || s.status == RunStatus.FAILED) {
            return; // terminal: a change after sign-off is a new run
        }
        for (String id : s.graph.topologicalOrder()) {
            if (!e.invalidated().contains(id)) {
                continue;
            }
            NodeState n = s.nodes.get(id);
            if (n.status().active()) {
                out.add(new CancelNode(s.runId, id, n.attempt(), "re-plan: " + e.cause()));
            }
            s.nodes.put(id, n.newVersion(Fallback.STANDARD, null));
        }
        if (s.status == RunStatus.AWAITING_HUMAN) {
            s.status = RunStatus.RUNNING;
        }
    }

    /**
     * Install (or replace) the task DAG for a placeholder. A replacement happens after a re-plan has
     * invalidated the previous tasks; tasks that are not pending cannot be replaced.
     */
    private static void onSpliced(RunState s, TasksSpliced e) {
        List<NodeSpec> previous = s.splices.get(e.placeholder());
        if (previous == null) {
            NodeState ph = s.nodes.get(e.placeholder());
            if (ph == null || ph.status() != NodeStatus.PENDING) {
                throw new IllegalStateException("splice target " + e.placeholder() + " is not pending");
            }
        } else {
            for (NodeSpec t : previous) {
                NodeState n = s.nodes.get(t.id());
                if (n != null && n.status() != NodeStatus.PENDING) {
                    throw new IllegalStateException("cannot replace task " + t.id() + " in state " + n.status());
                }
            }
        }
        Map<String, List<NodeSpec>> next = new LinkedHashMap<>(s.splices);
        next.put(e.placeholder(), e.tasks());
        GraphSpec g = s.applySplices(next);
        if (!g.hash().equals(e.newGraphHash())) {
            throw new IllegalStateException("spliced graph hash mismatch");
        }
        s.splices.put(e.placeholder(), e.tasks());
        s.graph = g;
        s.nodes.remove(e.placeholder());
        if (previous != null) {
            previous.forEach(t -> s.nodes.remove(t.id()));
        }
        // Keep node order topological so iteration and resume are deterministic.
        Map<String, NodeState> ordered = new LinkedHashMap<>();
        for (String id : g.topologicalOrder()) {
            ordered.put(id, s.nodes.getOrDefault(id, NodeState.initial()));
        }
        s.nodes.clear();
        s.nodes.putAll(ordered);
    }

    // ------------------------------------------------------------------ failure policy

    /** After an agent attempt failed and its checkpoint was restored: retry, fall back, or escalate. */
    private static void decideAgentRetry(RunState s, String id, List<Command> out) {
        NodeSpec spec = s.graph.node(id);
        NodeState n = s.nodes.get(id);
        FailureKind kind = n.lastFailure() == null ? FailureKind.UNKNOWN : n.lastFailure();
        if (kind == FailureKind.POLICY) {
            escalate(s, id, n, "policy denial blocks progress: " + n.feedback(), out);
            return;
        }
        if (kind == FailureKind.BLOCKED) {
            escalate(s, id, n, "agent reported blocked on consecutive attempts: " + n.feedback(), out);
            return;
        }
        Fallback level = switch (kind) {
            case TRANSIENT -> n.level();
            case STALLED ->
                n.level().compareTo(Fallback.ESCALATED_MODEL) < 0
                        ? Fallback.ESCALATED_MODEL
                        : n.level().next();
            default -> n.level().next();
        };
        boolean attemptsLeft = n.attemptsThisVersion() < spec.maxAttempts();
        boolean retriesLeft = s.retriesUsed < s.budget.maxRetries();
        if (level == Fallback.HUMAN || !attemptsLeft || !retriesLeft) {
            escalate(s, id, n, !retriesLeft ? "run retry budget exhausted" : "fallback chain exhausted", out);
            return;
        }
        s.retriesUsed++;
        NodeState waiting = n.withLevel(level).to(NodeStatus.RETRY_WAIT);
        s.nodes.put(id, waiting);
        Duration delay = kind == FailureKind.TRANSIENT ? backoff(s.runId, id, waiting.attempt()) : Duration.ZERO;
        out.add(new ScheduleRetry(s.runId, id, waiting.attempt(), delay));
    }

    /**
     * A gate or human review said no. Re-run the rework target and everything downstream of it with
     * the structured feedback, up to {@code maxRework} rounds; then escalate.
     */
    private static void afterGateFailure(RunState s, NodeSpec gate, String feedback, List<Command> out) {
        String target = gate.reworkOf();
        int used = s.reworkUsed.getOrDefault(gate.id(), 0);
        if (target == null || used >= gate.maxRework()) {
            escalateFailed(
                    s, gate.id(), target == null ? "gate failed with no rework path" : "rework limit reached", out);
            return;
        }
        s.reworkUsed.put(gate.id(), used + 1);
        Set<String> region = new LinkedHashSet<>();
        region.add(target);
        region.addAll(s.graph.downstreamClosure(target));
        for (String id : s.graph.topologicalOrder()) {
            if (!region.contains(id)) {
                continue;
            }
            NodeState n = s.nodes.get(id);
            if (n.status().active()) {
                out.add(new CancelNode(s.runId, id, n.attempt(), "rework requested by " + gate.id()));
            }
            boolean isTarget = id.equals(target);
            String guided = s.guidance.containsKey(gate.id())
                    ? feedback + "\n\nHuman guidance: " + s.guidance.get(gate.id())
                    : feedback;
            s.nodes.put(
                    id, n.newVersion(isTarget ? Fallback.WITH_FEEDBACK : Fallback.STANDARD, isTarget ? guided : null));
        }
        s.guidance.remove(gate.id()); // guidance applies to the one granted round
    }

    private static void escalate(RunState s, String id, NodeState n, String reason, List<Command> out) {
        s.nodes.put(id, n.to(NodeStatus.ESCALATED));
        out.add(new Escalate(s.runId, id, n.attempt(), reason));
    }

    /** A failed gate with no automatic path left waits on a human. */
    private static void escalateFailed(RunState s, String id, String reason, List<Command> out) {
        NodeState n = s.nodes.get(id);
        s.nodes.put(id, n.to(NodeStatus.ESCALATED));
        out.add(new Escalate(s.runId, id, n.attempt(), reason));
    }

    // ------------------------------------------------------------------ stop / budget

    private static void requestStop(RunState s, String reason, List<Command> out) {
        if (s.status == RunStatus.STOPPED_SAFE || s.status == RunStatus.SUCCEEDED || s.status == RunStatus.FAILED) {
            return;
        }
        s.status = RunStatus.STOPPING;
        s.reason = reason;
        cancelActive(s, reason, out);
        for (var entry : List.copyOf(s.nodes.entrySet())) {
            NodeStatus st = entry.getValue().status();
            // An ESCALATED node stays escalated through a stop: only a resolution clears it, never a resume.
            if (st == NodeStatus.RETRY_WAIT || st == NodeStatus.AWAITING_APPROVAL) {
                s.nodes.put(entry.getKey(), entry.getValue().to(NodeStatus.STOPPED_SAFE));
            }
        }
    }

    /** Cancel running attempts; agent attempts are compensated, others simply stop. */
    private static void cancelActive(RunState s, String reason, List<Command> out) {
        for (String id : s.graph.topologicalOrder()) {
            NodeState n = s.nodes.get(id);
            if (n.status() != NodeStatus.RUNNING) {
                continue;
            }
            out.add(new CancelNode(s.runId, id, n.attempt(), reason));
            if (s.graph.node(id).kind() == NodeKind.AGENT) {
                s.nodes.put(id, n.to(NodeStatus.COMPENSATING));
                out.add(new Compensate(s.runId, id, n.attempt()));
            } else {
                s.nodes.put(id, n.to(NodeStatus.CANCELLED));
            }
        }
    }

    private static void checkBudget(RunState s, List<Command> out) {
        if (overBudget(s)) {
            requestStop(s, "budget exhausted (BUD-01): " + s.used, out);
        }
    }

    private static boolean overBudget(RunState s) {
        Budget b = s.budget;
        Usage u = s.used;
        return u.tokens() > b.maxTokens() || u.usd() > b.maxUsd() || u.agentSeconds() > b.maxAgentSeconds();
    }

    // ------------------------------------------------------------------ scheduling

    private static void schedule(RunState s, List<Command> out) {
        if (s.status == RunStatus.STOPPING) {
            finishStopIfQuiet(s, out);
            return;
        }
        if (s.status != RunStatus.RUNNING && s.status != RunStatus.AWAITING_HUMAN) {
            return;
        }
        if (overBudget(s)) {
            // Checked before any work is issued, whatever led here (a resume, an approval, a late report): a resume
            // cannot spend past the budget.
            requestStop(s, "budget exhausted (BUD-01): " + s.used, out);
            finishStopIfQuiet(s, out);
            return;
        }
        for (String id : s.graph.topologicalOrder()) {
            NodeState n = s.nodes.get(id);
            if (n.status() != NodeStatus.PENDING || !depsSatisfied(s, s.graph.node(id))) {
                continue;
            }
            NodeSpec spec = s.graph.node(id);
            if (spec.kind() == NodeKind.HUMAN) {
                NodeState waiting = n.awaitingApproval();
                s.nodes.put(id, waiting);
                out.add(new RequestApproval(s.runId, id, waiting.attempt(), s.graph.hash()));
            } else {
                NodeState started = n.started();
                s.nodes.put(id, started);
                out.add(new StartNode(s.runId, id, started.attempt(), started.level(), started.feedback()));
            }
        }
        updateRunStatus(s, out);
    }

    private static boolean depsSatisfied(RunState s, NodeSpec spec) {
        if (spec.deps().isEmpty()) {
            return true;
        }
        if (spec.join() == JoinPolicy.ANY_SUCCEED) {
            return spec.deps().stream().anyMatch(d -> s.nodes.get(d).status().satisfied());
        }
        return spec.deps().stream().allMatch(d -> s.nodes.get(d).status().satisfied());
    }

    private static void updateRunStatus(RunState s, List<Command> out) {
        boolean allDone = s.nodes.values().stream().allMatch(n -> n.status().satisfied());
        if (allDone) {
            s.status = RunStatus.SUCCEEDED;
            out.add(new FinishRun(s.runId, RunStatus.SUCCEEDED, "all nodes satisfied"));
            return;
        }
        boolean moving =
                s.nodes.values().stream().anyMatch(n -> n.status().active() || n.status() == NodeStatus.RETRY_WAIT);
        boolean waitingOnHuman = s.nodes.values().stream()
                .anyMatch(n -> n.status() == NodeStatus.AWAITING_APPROVAL || n.status() == NodeStatus.ESCALATED);
        if (moving) {
            s.status = RunStatus.RUNNING;
        } else if (waitingOnHuman) {
            s.status = RunStatus.AWAITING_HUMAN;
        } else {
            // Nothing running, nothing waiting on a human, not done: a node failed with no path forward.
            s.status = RunStatus.FAILED;
            s.reason = "no runnable nodes remain";
            out.add(new FinishRun(s.runId, RunStatus.FAILED, s.reason));
        }
    }

    private static void finishStopIfQuiet(RunState s, List<Command> out) {
        boolean quiet = s.nodes.values().stream().noneMatch(n -> n.status().active());
        if (quiet) {
            for (var entry : List.copyOf(s.nodes.entrySet())) {
                if (entry.getValue().status() == NodeStatus.CANCELLED) {
                    s.nodes.put(entry.getKey(), entry.getValue().to(NodeStatus.STOPPED_SAFE));
                }
            }
            s.status = RunStatus.STOPPED_SAFE;
            out.add(new FinishRun(s.runId, RunStatus.STOPPED_SAFE, s.reason));
        }
    }

    /** Capped exponential backoff with full jitter, seeded from the idempotency key (pure and replayable). */
    static Duration backoff(String runId, String node, int attempt) {
        long ceiling = Math.min(BACKOFF_CAP.toMillis(), BACKOFF_BASE.toMillis() << Math.min(attempt, 20));
        long seed = Long.parseUnsignedLong(
                Hashing.sha256(runId + ":" + node + ":" + attempt).substring(0, 15), 16);
        return Duration.ofMillis(seed % (ceiling + 1));
    }
}
