package dev.marshal.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.FailureKind;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MetricsTest {

    static Metric metric(RunHistory h, String name) {
        return MetricsReport.compute(List.of(h)).stream()
                .filter(m -> m.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no metric " + name));
    }

    static double value(RunHistory h, String name) {
        return metric(h, name).value();
    }

    /** A fails once, is rolled back and retried; B in parallel; H approved; G passes. */
    static RunScript retryPath() {
        RunScript r = new RunScript().start().started("A", 1).started("B", 1);
        r.at(5).failed("A", 1, FailureKind.PERMANENT);
        r.at(6)
                .compensated("A", 1)
                .engine(new EngineEvent.RetryTimerFired("A", 1))
                .started("A", 2);
        r.at(16).succeeded("A", 2);
        r.at(20).succeeded("B", 1);
        r.at(30).engine(new EngineEvent.ApprovalGranted("H", "req-1", "human:will"));
        r.at(40).succeeded("G", 1);
        return r;
    }

    /** H rejected (rework A), then G fails, escalates, and a person retries it 100 s later. */
    static RunScript rescuePath() {
        RunScript r = new RunScript().start().started("A", 1).started("B", 1);
        r.at(10).succeeded("A", 1).succeeded("B", 1);
        r.at(20)
                .engine(new EngineEvent.ApprovalRejected("H", "req-1", "human:will", "spec unclear"))
                .started("A", 2);
        r.at(30).succeeded("A", 2);
        r.at(40)
                .engine(new EngineEvent.ApprovalGranted("H", "req-2", "human:will"))
                .started("G", 1);
        r.at(45).failed("G", 1, FailureKind.PERMANENT);
        r.at(145)
                .engine(new EngineEvent.EscalationResolved("G", true, "human:will", "flaky infra"))
                .started("G", 2);
        r.at(150).succeeded("G", 2);
        return r;
    }

    @Test
    void happyPathTimingAndParallelism() {
        RunHistory h = RunHistoryTest.happyPath().history();
        assertThat(value(h, "run.success_rate")).isEqualTo(1.0);
        assertThat(value(h, "latency.wall")).isEqualTo(80.0);
        assertThat(value(h, "latency.human_wait")).isEqualTo(60.0);
        assertThat(value(h, "latency.machine")).isEqualTo(20.0);
        assertThat(value(h, "parallelism.max")).isEqualTo(2.0);
        assertThat(value(h, "parallelism.time_over_one")).isEqualTo(10.0);
        assertThat(value(h, "stage.DOCUMENTATION.busy")).isEqualTo(20.0);
        assertThat(value(h, "stage.ARCHITECTURE_DESIGN.busy")).isEqualTo(60.0);
        Metric cp = metric(h, "critical_path");
        assertThat(cp.value()).isEqualTo(80.0);
        assertThat(cp.population()).endsWith("path A -> H -> G");
        assertThat(value(h, "node.first_pass_rate")).isEqualTo(1.0);
        assertThat(metric(h, "node.first_pass_rate").n()).isEqualTo(3);
        assertThat(value(h, "node.retry_frequency")).isZero();
    }

    @Test
    void costsArePerStageAndRoleWithCacheRatio() {
        RunHistory h = RunHistoryTest.happyPath().history();
        assertThat(value(h, "cost.tokens")).isEqualTo(1800.0);
        assertThat(value(h, "cost.list_usd")).isCloseTo(0.6, within(1e-9));
        assertThat(value(h, "cost.cache_read_ratio")).isCloseTo(3000.0 / 4500, within(1e-9));
        assertThat(value(h, "cost.tokens[stage=REQUIREMENTS]")).isEqualTo(1200.0);
        assertThat(value(h, "cost.list_usd[role=writer]")).isCloseTo(0.1, within(1e-9));
        assertThat(metric(h, "cost.cache_read_ratio[role=writer]").value()).isZero();
    }

    @Test
    void crashResumeDuplicatesAreNotDoubleCounted() {
        RunHistory h = RunHistoryTest.StaleAndDuplicates.script().history();
        assertThat(value(h, "node.retry_frequency")).isZero();
        assertThat(metric(h, "node.retry_frequency").n()).isEqualTo(3);
        assertThat(value(h, "node.first_pass_rate")).isEqualTo(1.0);
        assertThat(value(h, "cost.tokens")).isEqualTo(1200.0);
        assertThat(metric(h, "mttr.p50").n()).isZero();
        assertThat(metric(h, "mttr.p50").value()).isNull();
        assertThat(value(h, "latency.human_wait")).isEqualTo(60.0);
    }

    @Test
    void retryRollbackAndRecoveryTime() {
        RunHistory h = retryPath().history();
        assertThat(value(h, "node.first_pass_rate")).isCloseTo(2.0 / 3, within(1e-9));
        assertThat(value(h, "node.retry_frequency")).isEqualTo(0.25);
        assertThat(value(h, "rollback.frequency")).isEqualTo(1.0);
        assertThat(value(h, "rollback.count")).isEqualTo(1.0);
        assertThat(value(h, "mttr.p50")).isEqualTo(11.0);
        assertThat(metric(h, "mttr.p95").n()).isEqualTo(1);
        assertThat(value(h, "run.success_rate_unassisted")).isEqualTo(1.0);
    }

    @Test
    void staleResultAfterStopIsNotAFirstPass() {
        RunHistory h = RunHistoryTest.StopResume.script().history();
        assertThat(value(h, "node.first_pass_rate")).isCloseTo(1.0 / 3, within(1e-9));
        assertThat(value(h, "rollback.count")).isEqualTo(2.0);
        assertThat(metric(h, "rollback.frequency").value()).isNull();
        assertThat(value(h, "latency.wall")).isEqualTo(130.0);
    }

    @Test
    void humanRescueIsSeparatedAndExcludedFromRecoveryTime() {
        RunHistory h = rescuePath().history();
        assertThat(RunOutcome.of(h).humanRescued()).isTrue();
        assertThat(value(h, "run.success_rate")).isEqualTo(1.0);
        assertThat(value(h, "run.success_rate_unassisted")).isZero();
        assertThat(value(h, "mttr.p50")).isEqualTo(5.0);
        assertThat(value(h, "escalation.rate")).isEqualTo(0.25);
        assertThat(value(h, "escalation.count")).isEqualTo(1.0);
        assertThat(value(h, "latency.human_wait")).isEqualTo(20.0);
        assertThat(value(h, "latency.escalation_wait")).isEqualTo(100.0);
        assertThat(value(h, "latency.machine")).isEqualTo(30.0);
        assertThat(value(h, "node.first_pass_rate")).isCloseTo(2.0 / 3, within(1e-9));
        assertThat(value(h, "node.retry_frequency")).isEqualTo(0.4);
        assertThat(metric(h, "critical_path").population()).endsWith("path A -> H -> G");
        assertThat(value(h, "critical_path")).isEqualTo(130.0);
    }

    @Test
    void unfinishedRunsAreLeftOutOfSuccessRates() {
        RunHistory h = new RunScript()
                .start()
                .started("A", 1)
                .started("B", 1)
                .at(30)
                .succeeded("A", 1)
                .history();
        Metric success = metric(h, "run.success_rate");
        assertThat(success.value()).isNull();
        assertThat(success.n()).isZero();
        assertThat(metric(h, "latency.wall").population()).contains("unfinished");
        assertThat(value(h, "latency.human_wait")).isZero();
    }

    @Test
    void denialsTamperAndReviewPrecision() {
        RunScript r = new RunScript()
                .start()
                .started("A", 1)
                .allowed("A", 1, 1)
                .denial("A", 1, 2, "SEC-03", "contract/AcceptanceTest.java")
                .denial("A", 1, 2, "SEC-03", "contract/AcceptanceTest.java")
                .denial("A", 1, 3, "AUT-02", "pom.xml")
                .audit("contract.tamper", "G", 1, Map.of("locked", Map.of(), "found", Map.of()))
                .audit("test.disputed", "A", 1, Map.of("test_id", "T#x", "reason", "wrong"))
                .audit("gate.review", "J", 1, Map.of("blocking_confirmed", List.of(), "advisory", List.of("F1")))
                .audit(
                        "gate.review",
                        "J",
                        2,
                        Map.of(
                                "blocking_confirmed",
                                List.of("F2 a.java: bug (repro: R.java)"),
                                "advisory",
                                List.of("F3 b.java: style", "F4 c.java: npe [downgraded: repro test does not fail]")));
        RunHistory h = r.history();
        assertThat(value(h, "policy.denials")).isEqualTo(2.0);
        assertThat(metric(h, "policy.denials").n()).isEqualTo(3);
        assertThat(value(h, "policy.denials[SEC-03]")).isEqualTo(1.0);
        assertThat(value(h, "policy.denials[AUT-02]")).isEqualTo(1.0);
        assertThat(value(h, "tamper.attempts")).isEqualTo(3.0);
        assertThat(value(h, "review.blocking_confirmed")).isEqualTo(1.0);
        assertThat(value(h, "review.advisory")).isEqualTo(2.0);
        assertThat(value(h, "review.precision_proxy")).isEqualTo(0.5);
    }

    @Test
    void severalRunsArePooledInAnAllRunsScope() {
        MetricsReport report = MetricsReport.of(
                List.of(RunHistoryTest.happyPath().history(), rescuePath().history()));
        assertThat(report.scopes()).extracting(MetricsReport.Scope::name).containsExactly("r1", "r1", "all runs");
        Metric wall = report.scopes().getLast().metrics().stream()
                .filter(m -> m.name().equals("latency.wall.p50"))
                .findFirst()
                .orElseThrow();
        assertThat(wall.n()).isEqualTo(2);
        assertThat(wall.value()).isEqualTo(80.0);
        assertThat(report.runs()).extracting(RunOutcome::humanRescued).containsExactly(false, true);
    }

    @Test
    void displayFormatsByUnit() {
        assertThat(new Metric("x", 0.256, Metric.Unit.RATIO, "", "", 1).display())
                .isEqualTo("25.6%");
        assertThat(new Metric("x", 3725.0, Metric.Unit.SECONDS, "", "", 1).display())
                .isEqualTo("1h 02m 05s");
        assertThat(new Metric("x", 1234567.0, Metric.Unit.TOKENS, "", "", 1).display())
                .isEqualTo("1,234,567");
        assertThat(new Metric("x", null, Metric.Unit.USD, "", "", 0).display()).isEqualTo("n/a");
    }
}
