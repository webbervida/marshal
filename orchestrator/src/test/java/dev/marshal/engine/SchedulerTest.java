package dev.marshal.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.marshal.engine.Command.StartNode;
import dev.marshal.engine.EngineEvent.ApprovalExpired;
import dev.marshal.engine.EngineEvent.ApprovalRejected;
import dev.marshal.engine.EngineEvent.NodeSucceeded;
import dev.marshal.engine.EngineEvent.ResumeRequested;
import dev.marshal.engine.EngineEvent.StopRequested;
import dev.marshal.engine.EngineEvent.TasksSpliced;
import dev.marshal.graph.GraphLoader;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SchedulerTest {

    static final GraphSpec SDLC = GraphLoader.load(Path.of("../graph/sdlc.v1.yaml"));
    static final Budget BUDGET = new Budget(10_000_000, 100, 36_000, 20);

    static NodeSpec task(String id, String... deps) {
        return new NodeSpec(
                id,
                Stage.IMPLEMENTATION,
                NodeKind.AGENT,
                "implementer",
                List.of(deps),
                JoinPolicy.ALL_SUCCEED,
                3,
                0,
                null,
                Duration.ofMinutes(30),
                Set.of(),
                "task " + id);
    }

    static Sim sim() {
        Sim sim = new Sim(SDLC);
        sim.skipOnSuccess.put("R2", "H1"); // no material ambiguity -> the clarify wait is skipped
        sim.afterSuccess.put("D2", st -> {
            List<NodeSpec> tasks = List.of(task("I1"), task("I2", "I1"), task("I3", "I2"));
            return new TasksSpliced(
                    "IMPL", tasks, st.previewSplice("IMPL", tasks).hash());
        });
        return sim;
    }

    @Test
    void happyPathRunsAllSixStagesAndSucceeds() {
        Sim sim = sim().start(BUDGET).drain(10_000);
        assertThat(sim.state.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(sim.state.node("H1").status()).isEqualTo(NodeStatus.SKIPPED);
        assertThat(sim.state.graph().size()).isEqualTo(SDLC.size() - 1 + 3);
        assertThat(sim.compensations).isEmpty();
    }

    @Test
    void parallelRegionsStartTogether() {
        Sim sim = sim().start(BUDGET).drain(10_000);
        // (1) docs drafting starts alongside design
        assertThat(Sim.started(sim.commandsAfter(
                        e -> e instanceof NodeSucceeded s && s.node().equals("R3"))))
                .containsExactlyInAnyOrder("D1", "W1");
        // (3) contract authoring and decomposition start together after design
        assertThat(Sim.started(sim.commandsAfter(
                        e -> e instanceof NodeSucceeded s && s.node().equals("D1"))))
                .containsExactlyInAnyOrder("T0", "D2");
        // (2) testing fan-out: four verifiers start in one step
        assertThat(Sim.started(sim.commandsAfter(
                        e -> e instanceof NodeSucceeded s && s.node().equals("I3"))))
                .containsExactlyInAnyOrder("T1", "T2", "T3", "T4");
    }

    @Test
    void gateFailureReworksImplementationWithFeedbackAndCancelsSiblings() {
        Sim sim = sim();
        int[] t1Calls = {0};
        sim.script = c -> {
            if (c.node().equals("T1") && t1Calls[0]++ == 0) {
                return Sim.failure(c, FailureKind.PERMANENT, "LinkContractTest#req003 expected 404 got 500");
            }
            if (c.node().equals("T2")) {
                return null; // still running when T1 fails
            }
            return Sim.success(c);
        };
        sim.start(BUDGET).drain(200);
        assertThat(sim.cancels).extracting(Command.CancelNode::node).contains("T2");
        List<StartNode> i3Starts = sim.stepCommands.stream()
                .flatMap(List::stream)
                .filter(c -> c instanceof StartNode s && s.node().equals("I3"))
                .map(c -> (StartNode) c)
                .toList();
        assertThat(i3Starts).hasSize(2);
        assertThat(i3Starts.get(1).feedback()).contains("expected 404 got 500");
        assertThat(i3Starts.get(1).level()).isEqualTo(Fallback.WITH_FEEDBACK);
        assertThat(sim.startCount.get("I1")).isEqualTo(1); // earlier tasks are not re-run
        assertThat(sim.state.reworkUsed("T1")).isEqualTo(1);
    }

    @Test
    void reworkIsBoundedThenEscalates() {
        Sim sim = sim();
        sim.script =
                c -> c.node().equals("T4") ? Sim.failure(c, FailureKind.PERMANENT, "PIT 41% < 70%") : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        assertThat(sim.state.reworkUsed("T4")).isEqualTo(3);
        assertThat(sim.state.node("T4").status()).isEqualTo(NodeStatus.ESCALATED);
        assertThat(sim.state.status()).isEqualTo(RunStatus.AWAITING_HUMAN);
        assertThat(sim.escalations).extracting(Command.Escalate::node).containsExactly("T4");
    }

    @Test
    void anAgentBlockedOnConsecutiveAttemptsEscalatesAtOnce() {
        Sim sim = sim();
        int[] calls = {0};
        sim.script = c -> c.node().equals("I2")
                ? Sim.failure(
                        c, calls[0]++ == 0 ? FailureKind.PERMANENT : FailureKind.BLOCKED, "agent reported blocked: x")
                : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        assertThat(sim.state.node("I2").status()).isEqualTo(NodeStatus.ESCALATED);
        assertThat(sim.startCount.get("I2")).isEqualTo(2); // not the third attempt the chain would allow
        assertThat(sim.escalations)
                .singleElement()
                .satisfies(e -> assertThat(e.reason()).startsWith("agent reported blocked on consecutive attempts"));
    }

    @Test
    void aGateThatTimesOutIsRetriedThenEscalatedWithoutReworkingTheCode() {
        Sim sim = sim();
        String timeout =
                "quality gate (verify + mutation testing) timed out after 40 min (a gate time limit, not a code defect)";
        sim.script = c -> c.node().equals("T4") ? Sim.failure(c, FailureKind.TRANSIENT, timeout) : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        assertThat(sim.state.node("T4").status()).isEqualTo(NodeStatus.ESCALATED);
        assertThat(sim.state.reworkUsed("T4")).isZero();
        assertThat(sim.startCount.get("I3")).isEqualTo(1); // the implementer is never sent back
        assertThat(sim.escalations)
                .singleElement()
                .satisfies(e -> assertThat(e.reason())
                        .startsWith("gate could not run: ")
                        .contains("timed out"));
    }

    @Test
    void aGateFindingOnlyAnApprovalCanClearEscalatesWithoutReworkingTheCode() {
        // B4 trial 1: a CHG-01/02 approval finding went back to the implementer four times.
        Sim sim = sim();
        String finding = "security gate:\n- build/test configuration changed (CHG-01/02 require approval): pom.xml";
        sim.script = c -> c.node().equals("T2") ? Sim.failure(c, FailureKind.POLICY, finding) : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        assertThat(sim.state.node("T2").status()).isEqualTo(NodeStatus.ESCALATED);
        assertThat(sim.state.reworkUsed("T2")).isZero();
        assertThat(sim.startCount.get("I3")).isEqualTo(1);
        assertThat(sim.escalations)
                .singleElement()
                .satisfies(e -> assertThat(e.reason())
                        .startsWith("needs a human approval (rework cannot clear it): ")
                        .contains("CHG-01/02"));
    }

    @Test
    void humanRejectionReplansDesignAndReusesDocsDraft() {
        Sim sim = sim();
        sim.autoApprove = false;
        sim.start(BUDGET).drain(10_000);
        assertThat(sim.state.node("H2").status()).isEqualTo(NodeStatus.AWAITING_APPROVAL);
        sim.apply(new ApprovalRejected("H2", "req-1", "human:will", "use a bounded queue, not a thread per click"));
        sim.autoApprove = true;
        sim.drain(10_000);
        assertThat(sim.state.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(sim.startCount.get("D1")).isEqualTo(2);
        assertThat(sim.startCount.get("W1")).isEqualTo(1); // outside the invalidated region: reused
        StartNode d1Second = sim.stepCommands.stream()
                .flatMap(List::stream)
                .filter(c -> c instanceof StartNode s && s.node().equals("D1"))
                .map(c -> (StartNode) c)
                .reduce((a, b) -> b)
                .orElseThrow();
        assertThat(d1Second.feedback()).contains("bounded queue");
    }

    @Test
    void providerOutageRetriesWithBackoffThenOpensBreakerAndStopsSafe() {
        Sim sim = sim();
        // Outage begins once requirements are done: every agent call fails transiently.
        sim.script = c -> List.of("D1", "W1").contains(c.node())
                ? Sim.failure(c, FailureKind.TRANSIENT, "529 overloaded")
                : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        assertThat(sim.state.status()).isEqualTo(RunStatus.STOPPED_SAFE);
        assertThat(sim.state.reason()).contains("circuit breaker open for llm");
        int failedAttempts = sim.startCount.get("D1") + sim.startCount.get("W1");
        int compensated = sim.compensations.get("D1") + sim.compensations.get("W1");
        assertThat(compensated).isEqualTo(failedAttempts); // every partial attempt was rolled back
        assertThat(sim.state.nodes().values()).noneMatch(n -> n.status() == NodeStatus.ESCALATED);
        List<Command.ScheduleRetry> retries = sim.stepCommands.stream()
                .flatMap(List::stream)
                .filter(c -> c instanceof Command.ScheduleRetry)
                .map(c -> (Command.ScheduleRetry) c)
                .toList();
        assertThat(retries)
                .isNotEmpty()
                .allMatch(r -> !r.delay().isNegative() && r.delay().compareTo(Scheduler.BACKOFF_CAP) <= 0);
    }

    @Test
    void permanentFailuresWalkTheFallbackChainThenEscalate() {
        Sim sim = sim();
        sim.script =
                c -> c.node().equals("D1") ? Sim.failure(c, FailureKind.PERMANENT, "OpenAPI invalid") : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        List<Fallback> levels = sim.stepCommands.stream()
                .flatMap(List::stream)
                .filter(c -> c instanceof StartNode s && s.node().equals("D1"))
                .map(c -> ((StartNode) c).level())
                .toList();
        assertThat(levels).containsExactly(Fallback.STANDARD, Fallback.WITH_FEEDBACK, Fallback.ESCALATED_MODEL);
        assertThat(sim.state.node("D1").status()).isEqualTo(NodeStatus.ESCALATED);
        assertThat(sim.state.status()).isEqualTo(RunStatus.AWAITING_HUMAN);
    }

    @Test
    void stalledAgentSkipsStraightToEscalatedModel() {
        Sim sim = sim();
        sim.script = c -> c.node().equals("D1") && c.attempt() == 1
                ? Sim.failure(c, FailureKind.STALLED, "same failing test, equivalent diff")
                : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        List<Fallback> levels = sim.stepCommands.stream()
                .flatMap(List::stream)
                .filter(c -> c instanceof StartNode s && s.node().equals("D1"))
                .map(c -> ((StartNode) c).level())
                .toList();
        assertThat(levels).containsExactly(Fallback.STANDARD, Fallback.ESCALATED_MODEL);
        assertThat(sim.state.status()).isEqualTo(RunStatus.SUCCEEDED);
    }

    @Test
    void stopDuringFanOutCompensatesAndIsResumable() {
        Sim sim = sim();
        sim.script = c -> List.of("T1", "T2", "T3", "T4").contains(c.node()) ? null : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        sim.apply(new StopRequested("operator"));
        sim.drain(100);
        assertThat(sim.state.status()).isEqualTo(RunStatus.STOPPED_SAFE);
        assertThat(sim.compensations.get("T3")).isEqualTo(1); // the agent verifier is compensated
        assertThat(sim.state.nodes().values()).noneMatch(n -> n.status().active());

        sim.script = Sim::success;
        sim.apply(new ResumeRequested("human:will"));
        sim.drain(10_000);
        assertThat(sim.state.status()).isEqualTo(RunStatus.SUCCEEDED);
    }

    @Test
    void approvalTimeoutStopsSafeNeverGuesses() {
        Sim sim = sim();
        sim.autoApprove = false;
        sim.start(BUDGET).drain(10_000);
        sim.apply(new ApprovalExpired("H2", "req-1"));
        sim.drain(100);
        assertThat(sim.state.status()).isEqualTo(RunStatus.STOPPED_SAFE);
        assertThat(sim.state.node("IMPL")).isNull(); // spliced away
        assertThat(sim.state.node("I1").status()).isEqualTo(NodeStatus.PENDING);
    }

    @Test
    void budgetExhaustionStopsSafe() {
        Sim sim = sim();
        sim.script =
                c -> new NodeSucceeded(c.node(), c.attempt(), java.util.Map.of(), Set.of(), new Usage(400_000, 1, 60));
        sim.start(new Budget(1_000_000, 100, 36_000, 20)).drain(10_000);
        assertThat(sim.state.status()).isEqualTo(RunStatus.STOPPED_SAFE);
        assertThat(sim.state.reason()).contains("BUD-01");
    }

    @Test
    void sameEventsAlwaysProduceSameCommands() {
        Sim a = sim().start(BUDGET).drain(10_000);
        RunState replay = RunState.create("run-1", SDLC);
        for (int i = 0; i < a.events.size(); i++) {
            Scheduler.Step s = Scheduler.step(replay, a.events.get(i));
            assertThat(s.commands()).isEqualTo(a.stepCommands.get(i));
            replay = s.state();
        }
        assertThat(replay.status()).isEqualTo(RunStatus.SUCCEEDED);
    }

    @Test
    void crashAnywhereThenResumeReachesTheSameEndWithoutDuplicateEffects() {
        Sim reference = sim().start(BUDGET).drain(10_000);
        for (int cut = 1; cut < reference.events.size(); cut++) {
            // Rebuild state from the first `cut` logged events, as a restarted orchestrator would.
            Sim resumed = sim();
            for (int i = 0; i < cut; i++) {
                resumed.apply(reference.events.get(i));
            }
            resumed.queue.clear();
            // Effects whose results are already in the log count as executed.
            reference.events.subList(0, cut).forEach(e -> {
                if (e instanceof NodeSucceeded s) {
                    resumed.executedKeys.add("run-1:" + s.node() + ":" + s.attempt() + ":start");
                }
            });
            resumed.queue.addAll(Scheduler.resumeCommands(resumed.state));
            resumed.drain(10_000);
            final int at = cut;
            assertThat(resumed.state.status()).as("cut at %d", at).isEqualTo(RunStatus.SUCCEEDED);
            resumed.startCount.forEach((node, n) ->
                    assertThat(n).as("starts of %s after cut %d", node, at).isLessThanOrEqualTo(1));
        }
    }

    @Test
    void illegalTransitionsThrow() {
        NodeState s = NodeState.initial();
        assertThatThrownBy(() -> s.to(NodeStatus.SUCCEEDED)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void backoffIsCappedJitteredAndDeterministic() {
        for (int attempt = 1; attempt < 30; attempt++) {
            Duration d = Scheduler.backoff("r", "n", attempt);
            assertThat(d).isBetween(Duration.ZERO, Scheduler.BACKOFF_CAP);
            assertThat(Scheduler.backoff("r", "n", attempt)).isEqualTo(d);
        }
    }

    @Test
    void aGateThatCrashesIsRetriedAndNeverSendsTheCodeBackForRework() {
        Sim sim = sim();
        int[] t2 = {0};
        sim.script = c -> c.node().equals("T2") && t2[0]++ < 1
                ? Sim.failure(c, FailureKind.UNKNOWN, "executor error")
                : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        assertThat(sim.state.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(sim.startCount.get("T2")).isEqualTo(2);
        assertThat(sim.startCount.get("I3")).isEqualTo(1); // implementation not reworked for an infrastructure fault
    }

    @Test
    void aGateThatKeepsCrashingEscalatesInsteadOfLooping() {
        Sim sim = sim();
        sim.script =
                c -> c.node().equals("T2") ? Sim.failure(c, FailureKind.UNKNOWN, "executor error") : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        assertThat(sim.state.node("T2").status()).isEqualTo(NodeStatus.ESCALATED);
        assertThat(sim.startCount.get("I3")).isEqualTo(1);
    }

    @Test
    void retryingAnEscalatedGateGrantsOneMoreReworkRoundWithTheGuidance() {
        Sim sim = sim();
        int[] fails = {0};
        sim.script = c -> c.node().equals("T4") && fails[0]++ < 5
                ? Sim.failure(c, FailureKind.PERMANENT, "PIT low")
                : Sim.success(c);
        sim.start(BUDGET).drain(10_000);
        assertThat(sim.state.node("T4").status()).isEqualTo(NodeStatus.ESCALATED); // 1 + 3 rework rounds used
        sim.apply(new EngineEvent.EscalationResolved(
                "T4", true, "human:will", "kill the surviving mutants in LinkService"));
        sim.drain(10_000);
        assertThat(sim.state.status()).isEqualTo(RunStatus.SUCCEEDED);
        StartNode last = sim.stepCommands.stream()
                .flatMap(List::stream)
                .filter(c -> c instanceof StartNode st && st.node().equals("I3"))
                .map(c -> (StartNode) c)
                .reduce((a, b) -> b)
                .orElseThrow();
        assertThat(last.feedback()).contains("PIT low").contains("Human guidance: kill the surviving mutants");
    }
}
