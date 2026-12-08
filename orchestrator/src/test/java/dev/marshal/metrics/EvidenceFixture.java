package dev.marshal.metrics;

import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.FailureKind;
import dev.marshal.store.InMemoryEventLog;
import java.util.List;
import java.util.Map;

/** A complete run whose agent-written fields carry {@code hostile} text, for report rendering tests. */
public record EvidenceFixture(RunHistory history, InMemoryEventLog log) {

    public static EvidenceFixture withHostilePayloads(String hostile) {
        RunScript r = new RunScript().start().started("A", 1).started("B", 1);
        r.at(3).denial("A", 1, 1, "SEC-03", hostile);
        r.at(5)
                .agentAttempt("A", 1, "analyst", 1000, 100, 500, 0.2)
                .engine(new EngineEvent.NodeFailed(
                        "A", 1, FailureKind.PERMANENT, null, hostile, dev.marshal.engine.Usage.NONE));
        r.at(6)
                .compensated("A", 1)
                .engine(new EngineEvent.RetryTimerFired("A", 1))
                .started("A", 2);
        r.at(16).succeeded("A", 2);
        r.at(17)
                .audit(
                        "approval.requested",
                        null,
                        0,
                        Map.of(
                                "request_id",
                                "apr-1",
                                "action",
                                "SPEC_CONTRACT_APPROVAL",
                                "digests",
                                Map.of("spec/spec.yaml", "ab".repeat(32))));
        r.audit("approval.bound", "H", 1, Map.of("request_id", "apr-1"));
        r.at(20).succeeded("B", 1);
        r.at(30)
                .audit(
                        "approval.granted",
                        null,
                        0,
                        Map.of(
                                "request_id",
                                "apr-1",
                                "principal",
                                "human:will",
                                "role",
                                "HUMAN",
                                "profile",
                                "normal",
                                "releasable",
                                true));
        r.engine(new EngineEvent.ApprovalGranted("H", "apr-1", "human:will"));
        r.at(35)
                .started("G", 1)
                .audit(
                        "gate.acceptance",
                        "G",
                        1,
                        Map.of(
                                "tests_run",
                                40,
                                "failures",
                                2,
                                "skipped",
                                0,
                                "contract_missing",
                                List.of(),
                                "holdout_failed",
                                2));
        r.audit("test.disputed", "G", 1, Map.of("test_id", hostile, "reason", hostile));
        r.at(40).succeeded("G", 1);
        return new EvidenceFixture(r.history(), r.log);
    }
}
