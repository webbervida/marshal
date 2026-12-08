package dev.marshal.chaos;

import dev.marshal.engine.Budget;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.FailureKind;
import dev.marshal.engine.NodeStatus;
import dev.marshal.engine.RunState;
import dev.marshal.engine.RunStatus;
import dev.marshal.engine.Usage;
import dev.marshal.graph.GraphLoader;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import dev.marshal.host.DatabaseEnv;
import dev.marshal.run.NodeExecutor;
import dev.marshal.run.Orchestrator;
import dev.marshal.store.EventLog;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.store.JdbcEventLog;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import picocli.CommandLine.Option;

/**
 * The chaos matrix: each case drives the REAL orchestrator (event log, scheduler, resume) with an
 * in-process executor that injects one fault, then checks the outcome. No model calls: chaos tests
 * orchestration and recovery, not agents. With {@code --db} the runs are kept in the event log so
 * MTTR and rollback metrics have a population.
 */
@picocli.CommandLine.Command(name = "chaos", description = "Run the chaos matrix against the real orchestrator.")
public final class ChaosCommand implements Callable<Integer> {

    @Option(names = "--graph", defaultValue = "graph/sdlc.v3.yaml")
    Path graph;

    @Option(names = "--db", description = "record chaos runs in the event log (MARSHAL_DB) instead of memory")
    boolean db;

    static final Budget BUDGET = new Budget(Long.MAX_VALUE, 1e9, Long.MAX_VALUE, 25);

    record Outcome(String name, String expected, String observed, boolean pass) {}

    @Override
    public Integer call() throws Exception {
        GraphSpec g = GraphLoader.load(graph);
        EventLog log = db ? new JdbcEventLog(DatabaseEnv.fromEnvironment()) : new InMemoryEventLog();
        String stamp = Instant.now().toString().replaceAll("[^0-9]", "").substring(0, 14);
        List<Outcome> results = new ArrayList<>();
        results.add(crashBeforeEffect(log, g, "chaos-crash-before-" + stamp));
        results.add(crashAfterEffect(log, g, "chaos-crash-after-" + stamp));
        results.add(parallelBranchFails(log, g, "chaos-branch-fails-" + stamp));
        results.add(compensationFails(log, g, "chaos-comp-fails-" + stamp));
        results.add(approvalTimeout(log, g, "chaos-approval-timeout-" + stamp));
        results.add(stopDuringFanOut(log, g, "chaos-stop-fanout-" + stamp));
        results.add(providerOutage(log, g, "chaos-outage-" + stamp));
        results.add(upstreamMoves(log, g, "chaos-upstream-moves-" + stamp));
        System.out.printf("%-28s %-48s %-40s %s%n", "CASE", "EXPECTED", "OBSERVED", "");
        for (Outcome o : results) {
            System.out.printf(
                    "%-28s %-48s %-40s %s%n", o.name(), o.expected(), o.observed(), o.pass() ? "PASS" : "FAIL");
        }
        long failed = results.stream().filter(o -> !o.pass()).count();
        System.out.println(results.size() - failed + "/" + results.size() + " chaos cases passed"
                + (db ? " (runs recorded in the event log, ids end in " + stamp + ")" : ""));
        return failed == 0 ? 0 : 1;
    }

    // ------------------------------------------------------------------ cases

    /** The orchestrator process dies while D1 is running (its result never reached the log). */
    static Outcome crashBeforeEffect(EventLog log, GraphSpec g, String run) throws Exception {
        Faulty crashing = new Faulty();
        crashing.hangAt = "D1";
        killDuring(log, g, run, crashing);
        Faulty fresh = new Faulty();
        RunState s = runToEnd(log, g, run, fresh);
        boolean ok = s.status() == RunStatus.SUCCEEDED
                && fresh.effects.getOrDefault("R1", new AtomicInteger()).get() == 0
                && fresh.effects.get("D1").get() == 1;
        return new Outcome(
                "crash before side effect",
                "resume re-runs only D1; R1 not repeated",
                s.status() + ", D1 x" + fresh.effects.get("D1") + ", R1 x"
                        + fresh.effects.getOrDefault("R1", new AtomicInteger()),
                ok);
    }

    /**
     * D1's side effect happened (recorded in the executor's own effect ledger, as a workspace commit
     * would be) but the process died before its result was logged. On resume the executor sees the
     * idempotency key already applied and reports the result without repeating the effect.
     */
    static Outcome crashAfterEffect(EventLog log, GraphSpec g, String run) throws Exception {
        Map<String, Boolean> ledger = new ConcurrentHashMap<>();
        Faulty crashing = new Faulty();
        crashing.ledger = ledger;
        crashing.hangAfterEffectAt = "D1";
        killDuring(log, g, run, crashing);
        Faulty fresh = new Faulty();
        fresh.ledger = ledger;
        RunState s = runToEnd(log, g, run, fresh);
        long applied =
                ledger.keySet().stream().filter(k -> k.startsWith(run + ":D1:")).count();
        boolean ok = s.status() == RunStatus.SUCCEEDED && applied == 1 && fresh.duplicateEffects.get() == 0;
        return new Outcome(
                "crash after side effect",
                "effect applied once; result re-reported",
                s.status() + ", D1 effects=" + applied + ", dupes=" + fresh.duplicateEffects,
                ok);
    }

    /** T2 fails during the testing fan-out while T1/T3/T4 run: siblings cancelled, IMPL reworked, run recovers. */
    static Outcome parallelBranchFails(EventLog log, GraphSpec g, String run) throws Exception {
        Faulty f = new Faulty();
        AtomicInteger t2 = new AtomicInteger();
        f.failWhen = c -> c.node().equals("T2") && t2.incrementAndGet() == 1 ? FailureKind.PERMANENT : null;
        f.slow = Set.of("T1", "T3", "T4");
        RunState s = runToEnd(log, g, run, f);
        boolean ok = s.status() == RunStatus.SUCCEEDED
                && f.cancels.stream().anyMatch(n -> Set.of("T1", "T3", "T4").contains(n))
                && f.effects.get("I1").get() == 2;
        return new Outcome(
                "parallel branch fails",
                "siblings cancelled, I1 reworked, SUCCEEDED",
                s.status() + ", cancelled=" + f.cancels + ", I1 x" + f.effects.get("I1"),
                ok);
    }

    /** An agent attempt fails and then its compensation fails: the run must stop for a human. */
    static Outcome compensationFails(EventLog log, GraphSpec g, String run) throws Exception {
        Faulty f = new Faulty();
        f.failWhen = c -> c.node().equals("D1") ? FailureKind.PERMANENT : null;
        f.compensationFails = true;
        RunState s = runToEnd(log, g, run, f);
        boolean ok = s.status() == RunStatus.NEEDS_HUMAN;
        return new Outcome(
                "compensation fails",
                "NEEDS_HUMAN, nothing else runs",
                s.status().toString(),
                ok);
    }

    /** Nobody answers the spec approval: fail closed into a resumable safe stop. */
    static Outcome approvalTimeout(EventLog log, GraphSpec g, String run) throws Exception {
        Faulty f = new Faulty();
        f.approve = false;
        runToEnd(log, g, run, f);
        Orchestrator.submit(log, run, "orchestrator", new EngineEvent.ApprovalExpired("H2", "chaos"));
        RunState s = runToEnd(log, g, run, f);
        boolean ok = s.status() == RunStatus.STOPPED_SAFE && s.node("H2").status() == NodeStatus.STOPPED_SAFE;
        return new Outcome(
                "approval times out",
                "STOPPED_SAFE (fail closed), resumable",
                s.status() + ", H2=" + s.node("H2").status(),
                ok);
    }

    /** An operator stops the run while four verifiers run in parallel; then resumes it. */
    static Outcome stopDuringFanOut(EventLog log, GraphSpec g, String run) throws Exception {
        Faulty f = new Faulty();
        f.slow = Set.of("T1", "T2", "T3", "T4");
        f.stopWhenStarted = "T4";
        f.log = log;
        f.run = run;
        RunState stopped = runToEnd(log, g, run, f);
        boolean quiet =
                stopped.nodes().values().stream().noneMatch(n -> n.status().active());
        Orchestrator.submit(log, run, "human:operator", new EngineEvent.ResumeRequested("human:operator"));
        RunState s = runToEnd(log, g, run, new Faulty());
        boolean ok = stopped.status() == RunStatus.STOPPED_SAFE && quiet && s.status() == RunStatus.SUCCEEDED;
        return new Outcome(
                "stop during fan-out",
                "STOPPED_SAFE, nothing running; resume -> SUCCEEDED",
                stopped.status() + " -> " + s.status(),
                ok);
    }

    /** The model provider is down: transient failures back off, the breaker opens, the run stops safe; later resumes. */
    static Outcome providerOutage(EventLog log, GraphSpec g, String run) throws Exception {
        Faulty f = new Faulty();
        f.failWhen = c -> Set.of("D1", "W1").contains(c.node()) ? FailureKind.TRANSIENT : null;
        RunState down = runToEnd(log, g, run, f);
        Orchestrator.submit(log, run, "human:operator", new EngineEvent.ResumeRequested("human:operator"));
        RunState s = runToEnd(log, g, run, new Faulty());
        boolean ok = down.status() == RunStatus.STOPPED_SAFE
                && down.reason() != null
                && down.reason().contains("breaker")
                && s.status() == RunStatus.SUCCEEDED;
        return new Outcome(
                "provider outage",
                "breaker opens -> STOPPED_SAFE; resume -> SUCCEEDED",
                down.status() + " -> " + s.status(),
                ok);
    }

    /**
     * A colleague merges to main while the verifiers run. The change is applied at a safe point; every node
     * that declared CTX:upstream (the verifiers and everything after them) is invalidated and re-runs on the
     * new code; implementation and design are reused.
     */
    static Outcome upstreamMoves(EventLog log, GraphSpec g, String run) throws Exception {
        Faulty f = new Faulty();
        f.slow = Set.of("T1", "T2", "T3", "T4");
        f.injectUpstreamAt = "T2";
        RunState s = runToEnd(log, g, run, f);
        boolean replanned = log.read(run).stream().anyMatch(e -> e.type().equals("engine.Replanned"));
        boolean ok = s.status() == RunStatus.SUCCEEDED
                && replanned
                && f.effects.get("T1").get() == 2
                && f.effects.get("I1").get() == 1
                && f.effects.get("D1").get() == 1;
        return new Outcome(
                "main moves during fan-out",
                "verifiers re-run on new main; I1, D1 reused; SUCCEEDED",
                s.status() + ", T1 x" + f.effects.get("T1") + ", I1 x" + f.effects.get("I1"),
                ok);
    }

    // ------------------------------------------------------------------ harness

    static RunState runToEnd(EventLog log, GraphSpec g, String run, Faulty f) throws InterruptedException {
        f.log = log;
        f.run = run;
        return new Orchestrator(log, g, f, run).run(BUDGET);
    }

    /** Run until the executor signals it is hanging, then kill the orchestrator thread (simulated process death). */
    static void killDuring(EventLog log, GraphSpec g, String run, Faulty f) throws Exception {
        f.log = log;
        f.run = run;
        Thread t = Thread.ofVirtual().start(() -> {
            try {
                new Orchestrator(log, g, f, run).run(BUDGET);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        f.hanging.await();
        Thread.sleep(150);
        t.interrupt();
        t.join(5000);
    }

    /** In-process executor with injectable faults. Every node succeeds unless a fault says otherwise. */
    static final class Faulty implements NodeExecutor {
        final Map<String, AtomicInteger> effects = new ConcurrentHashMap<>();
        final List<String> cancels = java.util.Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger duplicateEffects = new AtomicInteger();
        final CountDownLatch hanging = new CountDownLatch(1);
        volatile Map<String, Boolean> ledger;
        volatile String hangAt;
        volatile String hangAfterEffectAt;
        volatile java.util.function.Function<dev.marshal.engine.Command.StartNode, FailureKind> failWhen = c -> null;
        volatile Set<String> slow = Set.of();
        volatile boolean compensationFails;
        volatile boolean approve = true;
        volatile String stopWhenStarted;
        volatile String injectUpstreamAt;
        volatile boolean upstreamApplied;
        volatile EventLog log;
        volatile String run;
        final Map<String, Thread> running = new ConcurrentHashMap<>();

        @Override
        public EngineEvent start(dev.marshal.engine.Command.StartNode c) {
            running.put(c.key(), Thread.currentThread());
            try {
                if (c.node().equals(injectUpstreamAt) && !upstreamApplied) {
                    log.append(dev.marshal.store.NewEvent.of(
                            run,
                            "colleague:alex",
                            "external.change.requested",
                            dev.marshal.util.Json.tree(
                                    Map.of("ctx", "CTX:upstream", "summary", "colleague merged to main"))));
                }
                if (c.node().equals(stopWhenStarted)) {
                    Orchestrator.submit(
                            log, run, "human:operator", new EngineEvent.StopRequested("operator stop during fan-out"));
                }
                if (c.node().equals(hangAt)) {
                    hanging.countDown();
                    Thread.sleep(Long.MAX_VALUE);
                }
                if (ledger != null && ledger.containsKey(c.key())) {
                    return succeeded(c); // effect already applied before the crash: report, don't repeat
                }
                effects.computeIfAbsent(c.node(), k -> new AtomicInteger()).incrementAndGet();
                if (ledger != null && ledger.put(c.key(), true) != null) {
                    duplicateEffects.incrementAndGet();
                }
                if (c.node().equals(hangAfterEffectAt)) {
                    hanging.countDown();
                    Thread.sleep(Long.MAX_VALUE);
                }
                if (slow.contains(c.node())) {
                    Thread.sleep(400);
                }
                FailureKind k = failWhen.apply(c);
                if (k != null) {
                    return new EngineEvent.NodeFailed(
                            c.node(),
                            c.attempt(),
                            k,
                            k == FailureKind.TRANSIENT ? "llm" : null,
                            "chaos fault " + k,
                            Usage.NONE);
                }
                return succeeded(c);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new EngineEvent.NodeFailed(
                        c.node(), c.attempt(), FailureKind.TRANSIENT, null, "cancelled", Usage.NONE);
            } finally {
                running.remove(c.key());
            }
        }

        private static EngineEvent succeeded(dev.marshal.engine.Command.StartNode c) {
            Set<String> skip = c.node().equals("R2") ? Set.of("H1") : Set.of();
            return new EngineEvent.NodeSucceeded(
                    c.node(), c.attempt(), Map.of("out", c.node() + "#" + c.attempt()), skip, new Usage(1000, 0.01, 1));
        }

        /** Apply a requested external change at a safe point (no implementation running), then re-plan on its key. */
        @Override
        public List<EngineEvent> poll(RunState state) {
            if (upstreamApplied || log == null) {
                return List.of();
            }
            boolean requested = log.read(run).stream().anyMatch(e -> e.type().equals("external.change.requested"));
            boolean implementing = state.nodes().entrySet().stream()
                    .anyMatch(e -> state.graph().node(e.getKey()).stage() == Stage.IMPLEMENTATION
                            && e.getValue().status().active());
            if (!requested || implementing) {
                return List.of();
            }
            upstreamApplied = true;
            log.append(dev.marshal.store.NewEvent.of(
                    run,
                    "colleague:alex",
                    "external.change.applied",
                    dev.marshal.util.Json.tree(Map.of("ctx", "CTX:upstream"))));
            Map<String, NodeStatus> st = new java.util.LinkedHashMap<>();
            state.nodes().forEach((k, v) -> st.put(k, v.status()));
            return List.of(dev.marshal.engine.Replanner.plan(
                    "colleague merged to main",
                    state.graph(),
                    Map.of("CTX:upstream", "a"),
                    Map.of("CTX:upstream", "b"),
                    st));
        }

        @Override
        public EngineEvent compensate(dev.marshal.engine.Command.Compensate c) {
            return compensationFails
                    ? new EngineEvent.CompensationFailed(c.node(), c.attempt(), "checkpoint restore failed (injected)")
                    : new EngineEvent.CompensationDone(c.node(), c.attempt());
        }

        @Override
        public void cancel(dev.marshal.engine.Command.CancelNode c) {
            cancels.add(c.node());
            Thread t = running.get(c.key().replace(":cancel", ":start"));
            if (t != null) {
                t.interrupt();
            }
        }

        @Override
        public void requestApproval(dev.marshal.engine.Command.RequestApproval c) {
            if (approve) {
                Orchestrator.submit(
                        log,
                        run,
                        "chaos:scripted-NOT-HUMAN",
                        new EngineEvent.ApprovalGranted(c.node(), "chaos-" + c.key(), "chaos:scripted-NOT-HUMAN"));
            }
        }

        @Override
        public void escalate(dev.marshal.engine.Command.Escalate c) {}

        @Override
        public List<EngineEvent> afterSuccess(EngineEvent.NodeSucceeded e, RunState state) {
            if (!e.node().equals("D2")) {
                return List.of();
            }
            List<NodeSpec> tasks = List.of(new NodeSpec(
                    "I1",
                    Stage.IMPLEMENTATION,
                    NodeKind.AGENT,
                    "implementer",
                    List.of(),
                    JoinPolicy.ALL_SUCCEED,
                    3,
                    0,
                    null,
                    Duration.ofMinutes(5),
                    Set.of("REQ-001"),
                    "chaos task"));
            return List.of(new EngineEvent.TasksSpliced(
                    "IMPL", tasks, state.previewSplice("IMPL", tasks).hash()));
        }
    }
}
