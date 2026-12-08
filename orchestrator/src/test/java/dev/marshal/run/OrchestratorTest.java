package dev.marshal.run;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.engine.Budget;
import dev.marshal.engine.Command;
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
import dev.marshal.store.InMemoryEventLog;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class OrchestratorTest {

    static final GraphSpec SDLC = GraphLoader.load(Path.of("../graph/sdlc.v1.yaml"));
    static final Budget BUDGET = new Budget(10_000_000, 100, 36_000, 20);

    /** In-process executor: every node succeeds; counts side effects; human nodes wait for submit(). */
    static class FakeExecutor implements NodeExecutor {
        final Map<String, AtomicInteger> starts = new ConcurrentHashMap<>();
        final Set<String> approvalRequests = ConcurrentHashMap.newKeySet();
        volatile String hangOn;
        final CountDownLatch hanging = new CountDownLatch(1);

        @Override
        public EngineEvent start(Command.StartNode c) {
            starts.computeIfAbsent(c.node(), k -> new AtomicInteger()).incrementAndGet();
            if (c.node().equals(hangOn)) {
                hanging.countDown();
                try {
                    Thread.sleep(Long.MAX_VALUE); // "process dies" while this node runs
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new EngineEvent.NodeFailed(
                        c.node(), c.attempt(), FailureKind.TRANSIENT, null, "killed", Usage.NONE);
            }
            Set<String> skip = c.node().equals("R2") ? Set.of("H1") : Set.of();
            return new EngineEvent.NodeSucceeded(c.node(), c.attempt(), Map.of("out", c.node()), skip, Usage.NONE);
        }

        @Override
        public EngineEvent compensate(Command.Compensate c) {
            return new EngineEvent.CompensationDone(c.node(), c.attempt());
        }

        @Override
        public void cancel(Command.CancelNode c) {}

        @Override
        public void requestApproval(Command.RequestApproval c) {
            approvalRequests.add(c.node());
        }

        @Override
        public void escalate(Command.Escalate c) {}

        @Override
        public List<EngineEvent> afterSuccess(EngineEvent.NodeSucceeded e, RunState state) {
            if (!e.node().equals("D2")) {
                return List.of();
            }
            List<NodeSpec> tasks = List.of(
                    new NodeSpec(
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
                            Set.of(),
                            ""),
                    new NodeSpec(
                            "I2",
                            Stage.IMPLEMENTATION,
                            NodeKind.AGENT,
                            "implementer",
                            List.of("I1"),
                            JoinPolicy.ALL_SUCCEED,
                            3,
                            0,
                            null,
                            Duration.ofMinutes(5),
                            Set.of(),
                            ""));
            return List.of(new EngineEvent.TasksSpliced(
                    "IMPL", tasks, state.previewSplice("IMPL", tasks).hash()));
        }
    }

    @Test
    void runsUntilHumanGateThenResumesAfterExternalApprovalAndMatchesReplay() throws Exception {
        var log = new InMemoryEventLog();
        var exec = new FakeExecutor();
        RunState waiting = new Orchestrator(log, SDLC, exec, "r1").run(BUDGET);
        assertThat(waiting.status()).isEqualTo(RunStatus.AWAITING_HUMAN);
        assertThat(exec.approvalRequests).containsExactly("H2");

        // The process exits; a human approves later from another process.
        Orchestrator.submit(log, "r1", "human:will", new EngineEvent.ApprovalGranted("H2", "q1", "human:will"));
        RunState atFinal = new Orchestrator(log, SDLC, exec, "r1").run(BUDGET);
        assertThat(atFinal.node("H3").status()).isEqualTo(NodeStatus.AWAITING_APPROVAL);
        Orchestrator.submit(log, "r1", "human:will", new EngineEvent.ApprovalGranted("H3", "q2", "human:will"));
        RunState done = new Orchestrator(log, SDLC, exec, "r1").run(BUDGET);

        assertThat(done.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(Orchestrator.rebuild(log, SDLC, "r1").nodes()).isEqualTo(done.nodes());
        exec.starts.forEach((node, n) -> assertThat(n.get()).as(node).isEqualTo(1));
        assertThat(log.verify("r1").ok()).isTrue();
    }

    @Test
    void crashMidRunThenResumeReissuesOnlyInFlightWork() throws Exception {
        var log = new InMemoryEventLog();
        var crashing = new FakeExecutor();
        crashing.hangOn = "D1";
        Thread loop = Thread.ofVirtual().start(() -> {
            try {
                new Orchestrator(log, SDLC, crashing, "r2").run(BUDGET);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        crashing.hanging.await();
        Thread.sleep(200); // let W1 (parallel with D1) finish
        loop.interrupt(); // the orchestrator process dies with D1 in flight
        loop.join(5000);

        var fresh = new FakeExecutor();
        RunState resumed = new Orchestrator(log, SDLC, fresh, "r2").run(BUDGET);
        assertThat(resumed.status()).isEqualTo(RunStatus.AWAITING_HUMAN);
        assertThat(fresh.starts).containsKey("D1"); // re-issued: its result never reached the log
        assertThat(fresh.starts).doesNotContainKeys("R1", "R2", "R3"); // completed before the crash: not repeated
        assertThat(log.verify("r2").ok()).isTrue();
    }
}
