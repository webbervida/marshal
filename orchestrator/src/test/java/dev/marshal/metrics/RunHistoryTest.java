package dev.marshal.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.FailureKind;
import dev.marshal.engine.RunState;
import dev.marshal.engine.RunStatus;
import dev.marshal.metrics.Attempt.Outcome;
import dev.marshal.metrics.Attempt.Phase;
import dev.marshal.run.Orchestrator;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class RunHistoryTest {

    static RunScript happyPath() {
        RunScript r = new RunScript().start().started("A", 1).started("B", 1);
        r.at(10).agentAttempt("A", 1, "analyst", 1000, 200, 3000, 0.5).succeeded("A", 1);
        r.at(20).agentAttempt("B", 1, "writer", 500, 100, 0, 0.1).succeeded("B", 1);
        r.at(70).engine(new EngineEvent.ApprovalGranted("H", "req-1", "human:will"));
        r.at(75).started("G", 1).at(80).succeeded("G", 1);
        return r;
    }

    @Test
    void replayEndsInTheStateOrchestratorRebuildProduces() {
        RunScript r = StaleAndDuplicates.script();
        RunHistory h = r.history();
        RunState rebuilt = Orchestrator.rebuild(r.log, RunScript.GRAPH, RunScript.RUN);
        assertThat(h.status()).isEqualTo(rebuilt.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(h.state().nodes()).isEqualTo(rebuilt.nodes());
    }

    @Test
    void attemptsCarryPhaseTimesAndOutcome() {
        RunHistory h = happyPath().history();
        assertThat(h.attempts())
                .extracting(Attempt::node, Attempt::phase, Attempt::outcome)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("A", Phase.EXECUTION, Outcome.SUCCEEDED),
                        org.assertj.core.groups.Tuple.tuple("B", Phase.EXECUTION, Outcome.SUCCEEDED),
                        org.assertj.core.groups.Tuple.tuple("H", Phase.APPROVAL, Outcome.SUCCEEDED),
                        org.assertj.core.groups.Tuple.tuple("G", Phase.EXECUTION, Outcome.SUCCEEDED));
        Attempt h1 = h.attempts().get(2);
        assertThat(h1.duration()).isEqualTo(Duration.ofSeconds(60));
        assertThat(h1.detail()).isEqualTo("granted by human:will");
        assertThat(h.attempts().getFirst().sessions()).hasSize(1);
        assertThat(h.finishedAt()).isEqualTo(RunScript.T0.plusSeconds(80));
    }

    @Test
    void anUnfinishedRunHasOpenSpansEndingAtItsLastEvent() {
        RunScript r =
                new RunScript().start().started("A", 1).started("B", 1).at(30).allowed("A", 1, 1);
        RunHistory h = r.history();
        assertThat(h.finished()).isFalse();
        assertThat(h.horizon()).isEqualTo(RunScript.T0.plusSeconds(30));
        assertThat(h.attempts()).allSatisfy(a -> {
            assertThat(a.outcome()).isEqualTo(Outcome.IN_PROGRESS);
            assertThat(a.end()).isEqualTo(h.horizon());
        });
    }

    @Test
    void identicalAuditRecordsCountOnceButDistinctOnesAllCount() {
        RunScript r = new RunScript()
                .start()
                .started("A", 1)
                .denial("A", 1, 1, "SEC-03", "contract/X.java")
                .denial("A", 1, 1, "SEC-03", "contract/X.java")
                .denial("A", 1, 2, "SEC-03", "contract/X.java");
        assertThat(r.history().audit("gateway.call")).hasSize(2);
    }

    /** A crash-resume, duplicate records and stale results, none of which may be double counted. */
    static final class StaleAndDuplicates {
        static RunScript script() {
            RunScript r = new RunScript().start().started("A", 1).started("B", 1);
            r.at(5).crashAndResume().started("A", 1).started("B", 1);
            r.at(10)
                    .agentAttempt("A", 1, "analyst", 1000, 200, 3000, 0.5)
                    .agentAttempt("A", 1, "analyst", 1000, 200, 3000, 0.5)
                    .succeeded("A", 1)
                    .duplicate(new EngineEvent.NodeSucceeded(
                            "A", 1, java.util.Map.of(), java.util.Set.of(), dev.marshal.engine.Usage.NONE));
            r.at(20).succeeded("B", 1);
            r.at(70)
                    .crashAndResume()
                    .engine(new EngineEvent.ApprovalGranted("H", "req-1", "human:will"))
                    .duplicate(new EngineEvent.ApprovalGranted("H", "req-1", "human:will"));
            r.at(75)
                    .started("G", 1)
                    .at(80)
                    .succeeded("G", 1)
                    .duplicate(new EngineEvent.NodeFailed(
                            "G", 1, FailureKind.PERMANENT, null, "late", dev.marshal.engine.Usage.NONE));
            return r;
        }
    }

    @Test
    void crashResumeDuplicatesAndStaleResultsDoNotCreateAttempts() {
        RunHistory h = StaleAndDuplicates.script().history();
        assertThat(h.attempts()).hasSize(4);
        Attempt a = h.attempts().getFirst();
        assertThat(a.starts()).isEqualTo(2);
        assertThat(a.sessions()).hasSize(1);
        assertThat(h.attempts()).allSatisfy(x -> assertThat(x.outcome()).isEqualTo(Outcome.SUCCEEDED));
        assertThat(h.audit("cmd.StartNode")).hasSize(3);
        assertThat(h.audit("cmd.RequestApproval")).hasSize(1);
        assertThat(h.events().stream()
                        .filter(e -> e.type().equals("cmd.StartNode"))
                        .count())
                .isEqualTo(5);
    }

    @Test
    void aResultArrivingAfterStopIsStaleAndTheAttemptCountsAsCancelled() {
        RunHistory h = StopResume.script().history();
        List<Attempt> a =
                h.attempts().stream().filter(x -> x.node().equals("A")).toList();
        assertThat(a)
                .extracting(Attempt::attempt, Attempt::outcome, Attempt::compensated)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, Outcome.CANCELLED, true),
                        org.assertj.core.groups.Tuple.tuple(2, Outcome.SUCCEEDED, false));
        assertThat(h.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(h.finishedAt()).isEqualTo(RunScript.T0.plusSeconds(130));
    }

    /** Operator stop while A and B run; A's result arrives late; resume; success. */
    static final class StopResume {
        static RunScript script() {
            RunScript r = new RunScript().start().started("A", 1).started("B", 1);
            r.at(5).engine(new EngineEvent.StopRequested("operator stop"));
            r.at(6).agentAttempt("A", 1, "analyst", 100, 10, 0, 0.01).succeeded("A", 1);
            r.at(7).compensated("A", 1).compensated("B", 1);
            assertThat(r.state().status()).isEqualTo(RunStatus.STOPPED_SAFE);
            r.at(100)
                    .engine(new EngineEvent.ResumeRequested("human:will"))
                    .started("A", 2)
                    .started("B", 2);
            r.at(110).succeeded("A", 2).succeeded("B", 2);
            r.at(120).engine(new EngineEvent.ApprovalGranted("H", "req-1", "human:will"));
            r.at(130).succeeded("G", 1);
            return r;
        }
    }

    @Test
    void anEventTheSchedulerRejectsStopsTheReplayAndIsReported() {
        RunScript r = new RunScript().start().started("A", 1).started("B", 1);
        r.at(5)
                .duplicate(new EngineEvent.TasksSpliced(
                        "G",
                        List.of(RunScript.node(
                                "G1",
                                dev.marshal.graph.Stage.TESTING,
                                dev.marshal.graph.NodeKind.GATE,
                                null,
                                List.of(),
                                1,
                                0,
                                null)),
                        "0".repeat(64)));
        r.at(10).succeeded("A", 1);
        RunHistory h = r.history();
        assertThat(h.replayError())
                .startsWith("seq ")
                .contains("engine.TasksSpliced")
                .contains("hash mismatch");
        assertThat(h.replayedTo()).isEqualTo(RunScript.T0.plusSeconds(5));
        assertThat(h.horizon()).isEqualTo(RunScript.T0.plusSeconds(10));
        assertThat(h.attempts()).allSatisfy(a -> assertThat(a.outcome()).isEqualTo(Outcome.IN_PROGRESS));
        assertThat(h.finished()).isFalse();
        assertThat(MetricsTest.metric(h, "node.retry_frequency").population()).contains("INCOMPLETE");
        assertThat(RunOutcome.of(h).replayError()).isEqualTo(h.replayError());
    }
}
