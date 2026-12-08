package dev.marshal.approvals;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.store.ConnectionFactory;
import dev.marshal.store.JdbcEventLog;
import dev.marshal.testing.MutableClock;
import dev.marshal.testing.TestPostgres;
import dev.marshal.util.Hashing;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Approval state survives a "restart": fresh log and service objects see the same status. */
class ApprovalsJdbcTest {

    @TempDir
    Path dir;

    @Test
    void statusAndReplayProtectionSurviveARestart() throws IOException {
        ConnectionFactory db = TestPostgres.migrated();
        TrustFixture fx = TrustFixture.create(dir);
        MutableClock clock = new MutableClock(Instant.now().truncatedTo(ChronoUnit.SECONDS));
        String run = "run-" + UUID.randomUUID();
        ArtifactState current =
                ArtifactState.of(Map.of("spec", Hashing.sha256("s")), Hashing.sha256("p"), Hashing.sha256("g"));
        Approvals before = new Approvals(new JdbcEventLog(db), fx.trust(), Profile.NORMAL, clock);
        ApprovalRequest r = before.request(
                run,
                HighImpactAction.FROZEN_CONTRACT_CHANGE,
                current.digests(),
                current.policyHash(),
                current.graphHash(),
                Role.HUMAN,
                Duration.ofMinutes(10));
        SignedApproval signed = fx.sign(
                ApprovalPayload.forRequest(r, Decision.APPROVE, "", TrustFixture.HUMAN, clock.instant()),
                TrustFixture.HUMAN);
        assertThat(before.submit(run, signed, current)).isInstanceOf(SubmitOutcome.Granted.class);

        Approvals after = new Approvals(new JdbcEventLog(db), fx.trust(), Profile.NORMAL, clock);
        assertThat(after.status(run, r.requestId())).contains(ApprovalStatus.GRANTED);
        assertThat(((SubmitOutcome.Invalid) after.submit(run, signed, current)).reason())
                .isEqualTo(InvalidReason.REPLAY);
        clock.advance(Duration.ofHours(1));
        assertThat(after.status(run, r.requestId()))
                .as("a decided request never expires")
                .contains(ApprovalStatus.GRANTED);
    }
}
