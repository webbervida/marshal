package dev.marshal.anchor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.anchor.AnchorReport.Status;
import dev.marshal.anchor.AnchorReport.Verdict;
import dev.marshal.store.ConnectionFactory;
import dev.marshal.store.EventLog;
import dev.marshal.store.JdbcEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.store.TamperTool;
import dev.marshal.testing.TestPostgres;
import dev.marshal.util.Json;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The reason anchors exist, demonstrated on Postgres with {@link TamperTool}: a full rewrite with
 * recomputed hashes passes the chain's own verification but not the anchors.
 */
class AnchorVerifierTest {

    @TempDir
    static Path shared;

    static LocalTsa tsa;
    static AnchorKey key;

    @TempDir
    Path dir;

    final ConnectionFactory db = TestPostgres.migrated();
    final EventLog log = new JdbcEventLog(db);
    final String run = "run-" + UUID.randomUUID();
    final JsonNode forged = Json.tree(Map.of("approved", true, "by", "human:mallory"));

    GitAnchorRepo git;
    TsaStore store;

    @BeforeAll
    static void infrastructure() throws IOException {
        key = AnchorKey.create(shared, "anchor");
        tsa = LocalTsa.start(shared);
    }

    @AfterAll
    static void stop() {
        if (tsa != null) {
            tsa.close();
        }
    }

    @BeforeEach
    void stores() {
        git = new GitAnchorRepo(dir.resolve("anchors.git"), TagPublisher.LOCAL_ONLY);
        store = new TsaStore(dir.resolve("tsa"));
    }

    void append(int n) {
        for (int i = 0; i < n; i++) {
            log.append(NewEvent.of(run, "orchestrator", "t", Json.tree(Map.of("i", i))));
        }
    }

    void anchorNow() {
        TimestampAuthority authority = new TimestampAuthority(tsa.url(), tsa.caFile());
        Anchorer.Outcome o = new Anchorer(log, Clock.systemUTC())
                .anchor(
                        run,
                        List.of(
                                new Anchorer.Sink("git", s -> git.create(s, key.key())),
                                new Anchorer.Sink("tsa", s -> store.save(authority.stamp(s)))));
        assertThat(o.results()).allMatch(r -> r instanceof Anchorer.Result.Made);
    }

    AnchorReport verify() {
        return new AnchorVerifier(
                        log,
                        List.of(AnchorSource.git(git, key.allowedSigners()), AnchorSource.tsa(store, tsa.caFile())))
                .verify(run);
    }

    @Test
    void anUntamperedRunConfirmsEveryAnchorAndReportsTheUnprotectedTail() {
        append(5);
        anchorNow(); // anchors seq 5, then records seq 6 and 7
        append(3);

        AnchorReport report = verify();

        assertThat(report.verdict()).isEqualTo(Verdict.OK);
        assertThat(report.findings())
                .extracting(AnchorReport.Finding::status)
                .containsExactly(Status.CONFIRMED, Status.CONFIRMED);
        assertThat(report.lastConfirmedSeq()).hasValue(5);
        assertThat(report.unprotectedTail()).isEqualTo(5);
    }

    @Test
    void aFullRewritePassesTheChainButNotTheAnchors() throws SQLException {
        append(5);
        anchorNow();
        try (Connection owner = db.open()) {
            TamperTool.fullRewrite(owner, run, 3, forged);
        }

        assertThat(log.verify(run).ok())
                .as("the forged chain is internally consistent")
                .isTrue();
        AnchorReport report = verify();
        assertThat(report.chain().ok()).isTrue();
        assertThat(report.verdict()).isEqualTo(Verdict.ANCHOR_MISMATCH);
        assertThat(report.firstMismatchSeq()).hasValue(5);
        assertThat(report.findings())
                .extracting(AnchorReport.Finding::status)
                .containsExactly(Status.MISMATCH, Status.MISMATCH);
    }

    @Test
    void aRewriteAfterTheLastAnchorIsInTheReportedUnprotectedTail() throws SQLException {
        append(3);
        anchorNow(); // anchors seq 3
        append(2); // seq 6, 7
        try (Connection owner = db.open()) {
            TamperTool.fullRewrite(owner, run, 6, forged);
        }

        AnchorReport report = verify();
        assertThat(report.verdict()).isEqualTo(Verdict.OK);
        assertThat(report.unprotectedTail()).isEqualTo(4);
    }

    @Test
    void anInPlaceEditIsCaughtByBothTheChainAndTheAnchorVerifier() throws SQLException {
        append(5);
        anchorNow();
        try (Connection owner = db.open()) {
            TamperTool.naiveEdit(owner, run, 3, forged);
        }

        assertThat(log.verify(run).ok()).isFalse();
        AnchorReport report = verify();
        assertThat(report.verdict()).isEqualTo(Verdict.CHAIN_BROKEN);
        assertThat(report.ok()).isFalse();
    }

    @Test
    void anAnchorSignedByAnUntrustedKeyIsInvalid() throws IOException {
        append(2);
        AnchorKey attacker = AnchorKey.create(dir, "attacker");
        new Anchorer(log, Clock.systemUTC())
                .anchor(run, List.of(new Anchorer.Sink("git", s -> git.create(s, attacker.key()))));

        AnchorReport report = verify();
        assertThat(report.verdict()).isEqualTo(Verdict.ANCHOR_INVALID);
        assertThat(report.unprotectedTail()).isEqualTo(3);
    }

    @Test
    void withoutTrustRootsAnchorsStillCatchMismatchesButProtectNothing() throws SQLException {
        append(4);
        anchorNow();
        AnchorVerifier unauthenticated =
                new AnchorVerifier(log, List.of(AnchorSource.git(git, null), AnchorSource.tsa(store, null)));

        AnchorReport clean = unauthenticated.verify(run);
        // Nothing contradicts the log, but nothing authenticated vouches for it either: not OK.
        assertThat(clean.verdict()).isEqualTo(Verdict.NOT_ANCHORED);
        assertThat(clean.ok()).isFalse();
        assertThat(clean.findings()).extracting(AnchorReport.Finding::status).containsOnly(Status.UNVERIFIED);
        assertThat(clean.unprotectedTail()).isEqualTo(6);

        try (Connection owner = db.open()) {
            TamperTool.fullRewrite(owner, run, 1, forged);
        }
        assertThat(unauthenticated.verify(run).verdict()).isEqualTo(Verdict.ANCHOR_MISMATCH);
    }
}
