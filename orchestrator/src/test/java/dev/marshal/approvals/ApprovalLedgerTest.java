package dev.marshal.approvals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.marshal.store.EventLog;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Projection rules over hand-written events, independent of signing. */
class ApprovalLedgerTest {

    final EventLog log = new InMemoryEventLog();
    final Instant t0 = Instant.parse("2026-12-01T00:00:00Z");
    final ApprovalRequest request = new ApprovalRequest(
            "apr-1",
            "run-1",
            HighImpactAction.RELEASE_SIGNOFF,
            new TreeMap<>(Map.of("a", Hashing.sha256("a"))),
            Hashing.sha256("p"),
            Hashing.sha256("g"),
            "cd".repeat(32),
            t0,
            t0.plusSeconds(60),
            Role.HUMAN);

    void append(String type, Object payload) {
        log.append(NewEvent.of("run-1", "test", type, Json.tree(payload)));
    }

    ApprovalStatus statusAt(Instant now) {
        return ApprovalLedger.project(log.read("run-1"))
                .entry("apr-1")
                .orElseThrow()
                .statusAt(now);
    }

    @Test
    void theFirstDecisionWins() {
        log.append(NewEvent.of("run-1", "test", ApprovalLedger.REQUESTED, request.toPayload()));
        append(ApprovalLedger.REJECTED, Map.of("request_id", "apr-1"));
        append(ApprovalLedger.GRANTED, Map.of("request_id", "apr-1"));

        assertThat(statusAt(t0)).isEqualTo(ApprovalStatus.REJECTED);
    }

    @Test
    void invalidSubmissionsChangeNothingAndExpiryIsDerivedFromTime() {
        log.append(NewEvent.of("run-1", "test", ApprovalLedger.REQUESTED, request.toPayload()));
        append(ApprovalLedger.INVALID, Map.of("request_id", "apr-1", "reason", "BAD_SIGNATURE"));

        assertThat(statusAt(t0.plusSeconds(59))).isEqualTo(ApprovalStatus.PENDING);
        assertThat(statusAt(t0.plusSeconds(60))).isEqualTo(ApprovalStatus.EXPIRED);
    }

    @Test
    void aVoidedApprovalStaysVoided() {
        log.append(NewEvent.of("run-1", "test", ApprovalLedger.REQUESTED, request.toPayload()));
        append(ApprovalLedger.GRANTED, Map.of("request_id", "apr-1"));
        append(ApprovalLedger.VOIDED, Map.of("request_id", "apr-1"));
        append(ApprovalLedger.GRANTED, Map.of("request_id", "apr-1"));

        assertThat(statusAt(t0)).isEqualTo(ApprovalStatus.VOIDED);
    }

    @Test
    void aDuplicatedRequestIdIsRefusedRatherThanGuessed() {
        log.append(NewEvent.of("run-1", "test", ApprovalLedger.REQUESTED, request.toPayload()));
        log.append(NewEvent.of("run-1", "test", ApprovalLedger.REQUESTED, request.toPayload()));

        assertThatThrownBy(() -> ApprovalLedger.project(log.read("run-1"))).isInstanceOf(IllegalStateException.class);
    }
}
