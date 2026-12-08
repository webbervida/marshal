package dev.marshal.run;

import dev.marshal.engine.Budget;
import dev.marshal.engine.Command;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.RunState;
import dev.marshal.engine.RunStatus;
import dev.marshal.engine.Scheduler;
import dev.marshal.graph.GraphSpec;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Json;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The event loop. One thread owns the state: it appends each event to the log, folds it through the
 * pure {@link Scheduler}, and hands the resulting commands to workers on virtual threads. Workers
 * never touch state; they only produce events. After a crash, {@code run()} rebuilds the state from
 * the log and re-issues only in-flight work.
 */
public final class Orchestrator {

    private final EventLog log;
    private final GraphSpec graph;
    private final NodeExecutor executor;
    private final String runId;
    private final BlockingQueue<EngineEvent> inbox = new LinkedBlockingQueue<>();
    private final Set<String> issued = new HashSet<>();
    private RunState state;
    private int inFlight;
    /** Every log record with seq <= this has been folded, in log order. */
    private long processedUpTo;

    public Orchestrator(EventLog log, GraphSpec graph, NodeExecutor executor, String runId) {
        this.log = log;
        this.graph = graph;
        this.executor = executor;
        this.runId = runId;
    }

    /** Fold the run's engine events from the log. Pure: same log, same state. */
    public RunState state() {
        return state;
    }

    public static RunState rebuild(EventLog log, GraphSpec graph, String runId) {
        RunState s = RunState.create(runId, graph);
        for (Event e : log.read(runId)) {
            var decoded = EventCodec.decode(e);
            if (decoded.isPresent()) {
                s = Scheduler.step(s, decoded.get()).state();
            }
        }
        return s;
    }

    /** Append an externally produced event (approval, stop, resume) without running the loop. */
    public static void submit(EventLog log, String runId, String actor, EngineEvent e) {
        log.append(EventCodec.encode(runId, actor, e));
    }

    /**
     * Drive the run until it is terminal or waiting on a human with nothing in flight. Returns the
     * final state; the process may exit and a later call resumes from the log.
     */
    public RunState run(Budget budget) throws InterruptedException {
        List<Event> existing = log.read(runId);
        state = rebuild(log, graph, runId);
        processedUpTo =
                existing.isEmpty() ? 0 : existing.get(existing.size() - 1).seq();
        List<Command> pending = new ArrayList<>();
        if (existing.stream().noneMatch(e -> e.type().equals("engine.RunStarted"))) {
            pending.addAll(append(new EngineEvent.RunStarted(graph.hash(), budget), "orchestrator"));
        } else {
            record("run.resumed", Map.of("status", state.status().name()));
            // Fold what happened while no loop ran (a decision, an expiry) before re-issuing in-flight work,
            // so a request that just expired is not re-issued on its way to a safe stop.
            executor.poll(state).forEach(x -> log.append(EventCodec.encode(runId, "orchestrator", x)));
            List<Command> folded = foldNew();
            pending.addAll(Scheduler.resumeCommands(state));
            pending.addAll(folded);
        }
        try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
            dispatch(pending, workers);
            while (true) {
                if (quiescent()) {
                    // Before exiting, fold anything that arrived meanwhile (e.g. a signature written just now).
                    executor.poll(state).forEach(x -> log.append(EventCodec.encode(runId, "orchestrator", x)));
                    List<Command> late = foldNew();
                    if (late.isEmpty() && quiescent()) {
                        break;
                    }
                    dispatch(late, workers);
                    continue;
                }
                EngineEvent next = inbox.poll(1, TimeUnit.SECONDS);
                if (next == null) {
                    executor.poll(state).forEach(x -> log.append(EventCodec.encode(runId, "orchestrator", x)));
                    dispatch(foldNew(), workers); // pick up externally appended events (approvals, stop)
                    continue;
                }
                inFlight--;
                dispatch(append(next, actorOf(next)), workers);
                if (next instanceof EngineEvent.NodeSucceeded
                        || next instanceof EngineEvent.NodeFailed
                        || next instanceof EngineEvent.CompensationDone) {
                    // A node just finished: a safe point to fold in external facts (approvals, other teams' changes).
                    executor.poll(state).forEach(x -> log.append(EventCodec.encode(runId, "orchestrator", x)));
                    dispatch(foldNew(), workers);
                }
            }
        }
        return state;
    }

    private boolean quiescent() {
        if (inFlight > 0) {
            return false;
        }
        RunStatus st = state.status();
        return st != RunStatus.RUNNING && st != RunStatus.STOPPING;
    }

    private List<Command> append(EngineEvent e, String actor) {
        log.append(EventCodec.encode(runId, actor, e));
        return foldNew();
    }

    /**
     * Fold every record after {@link #processedUpTo} in log order, including ones other processes
     * appended. This keeps the live state identical to a replay of the log.
     */
    private List<Command> foldNew() {
        List<Command> cmds = new ArrayList<>();
        while (true) {
            List<Event> batch = log.readAfter(runId, processedUpTo);
            if (batch.isEmpty()) {
                return cmds;
            }
            List<EngineEvent> extras = new ArrayList<>();
            for (Event ev : batch) {
                processedUpTo = ev.seq();
                var decoded = EventCodec.decode(ev);
                if (decoded.isEmpty()) {
                    executor.translate(ev).ifPresent(extras::add);
                    continue;
                }
                Scheduler.Step step = Scheduler.step(state, decoded.get());
                state = step.state();
                cmds.addAll(step.commands());
                if (decoded.get() instanceof EngineEvent.NodeSucceeded ok) {
                    extras.addAll(executor.afterSuccess(ok, state));
                }
            }
            extras.forEach(x -> log.append(EventCodec.encode(runId, "orchestrator", x)));
        }
    }

    private void dispatch(List<Command> cmds, ExecutorService workers) {
        for (Command c : cmds) {
            if (!issued.add(c.key()) && !(c instanceof Command.CancelNode)) {
                continue;
            }
            record("cmd." + c.getClass().getSimpleName(), Map.of("key", c.key(), "command", Json.tree(c)));
            switch (c) {
                case Command.StartNode s ->
                    async(
                            workers,
                            () -> {
                                inbox.add(new EngineEvent.NodeStarted(s.node(), s.attempt(), s.level()));
                                return guarded(s);
                            },
                            2);
                case Command.Compensate k -> async(workers, () -> guardedCompensate(k), 1);
                case Command.ScheduleRetry r ->
                    async(
                            workers,
                            () -> {
                                Thread.sleep(r.delay().toMillis());
                                return new EngineEvent.RetryTimerFired(r.node(), r.attempt());
                            },
                            1);
                case Command.CancelNode k -> executor.cancel(k);
                case Command.RequestApproval a -> executor.requestApproval(a);
                case Command.Escalate x -> executor.escalate(x);
                case Command.FinishRun f ->
                    record("run.finished", Map.of("status", f.status().name(), "reason", String.valueOf(f.reason())));
            }
        }
    }

    private EngineEvent guarded(Command.StartNode s) {
        try {
            return executor.start(s);
        } catch (RuntimeException e) {
            return new EngineEvent.NodeFailed(
                    s.node(),
                    s.attempt(),
                    dev.marshal.engine.FailureKind.UNKNOWN,
                    null,
                    "executor error: " + e,
                    dev.marshal.engine.Usage.NONE);
        }
    }

    /** A compensation that throws is recorded as failed (the node then needs a person), never lost. */
    private EngineEvent guardedCompensate(Command.Compensate k) {
        try {
            return executor.compensate(k);
        } catch (RuntimeException e) {
            return new EngineEvent.CompensationFailed(k.node(), k.attempt(), "compensation error: " + e);
        }
    }

    private interface Work {
        EngineEvent call() throws Exception;
    }

    /** @param events how many inbox events this work will produce (StartNode emits NodeStarted + result) */
    private void async(ExecutorService workers, Work w, int events) {
        inFlight += events;
        Future<?> unused = workers.submit(() -> {
            try {
                inbox.add(w.call());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private void record(String type, Map<String, Object> payload) {
        log.append(NewEvent.of(runId, "orchestrator", type, Json.tree(payload)));
    }

    private static String actorOf(EngineEvent e) {
        return switch (e) {
            case EngineEvent.ApprovalGranted a -> a.principal();
            case EngineEvent.ApprovalRejected a -> a.principal();
            case EngineEvent.NodeSucceeded s -> "executor";
            case EngineEvent.NodeFailed f -> "executor";
            default -> "orchestrator";
        };
    }
}
