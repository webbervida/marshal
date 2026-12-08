package dev.marshal.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.marshal.store.VerifyReport.Broken;
import dev.marshal.store.VerifyReport.Reason;
import dev.marshal.util.Hashing;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JdbcEventLogTest extends EventLogContract {

    @Override
    protected EventLog newLog(Clock clock) {
        return new JdbcEventLog(TestDb.migrated(), clock);
    }

    private String runWithEvents(EventLog log, int n) {
        String run = newRunId();
        for (int i = 0; i < n; i++) {
            log.append(NewEvent.of(run, "orchestrator", "t", payload(i)));
        }
        return run;
    }

    @Test
    void migrationIsIdempotent() throws SQLException {
        ConnectionFactory db = TestDb.migrated();
        try (Connection c = db.open()) {
            Schema.migrate(c);
            Schema.migrate(c);
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE events SET actor = 'human:mallory' WHERE run_id = '%s'",
                "DELETE FROM events WHERE run_id = '%s'",
                "TRUNCATE events",
                "UPDATE blobs SET bytes = '\\x00' WHERE sha256 = '%s'",
                "DELETE FROM blobs WHERE sha256 = '%s'",
                "TRUNCATE blobs"
            })
    void databaseRejectsMutationOfAppendOnlyTables(String template) throws SQLException {
        EventLog log = newLog();
        String run = runWithEvents(log, 2);
        String blob = log.putBlob(("x" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));
        String key = template.contains("blobs") ? blob : run;

        try (Connection c = TestDb.migrated().open();
                Statement s = c.createStatement()) {
            assertThatThrownBy(() -> s.execute(template.formatted(key)))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("append-only");
        }
        assertThat(log.read(run)).hasSize(2);
        assertThat(log.getBlob(blob)).isPresent();
    }

    @Test
    void verifyCatchesInPlacePayloadEdit() throws SQLException {
        EventLog log = newLog();
        String run = runWithEvents(log, 3);
        TestDb.asOwnerBypassingTriggers(
                "UPDATE events SET payload_canonical = '{\"n\":42}'" + " WHERE run_id = '" + run + "' AND seq = 2");

        assertBroken(log.verify(run), 2, Reason.PAYLOAD_HASH_MISMATCH, 1);
    }

    @Test
    void verifyCatchesHeaderEdit() throws SQLException {
        EventLog log = newLog();
        String run = runWithEvents(log, 3);
        TestDb.asOwnerBypassingTriggers(
                "UPDATE events SET actor = 'human:mallory'" + " WHERE run_id = '" + run + "' AND seq = 2");

        assertBroken(log.verify(run), 2, Reason.HASH_MISMATCH, 1);
    }

    @Test
    void verifyCatchesBrokenLink() throws SQLException {
        EventLog log = newLog();
        String run = runWithEvents(log, 3);
        TestDb.asOwnerBypassingTriggers("UPDATE events SET prev_hash = '" + Hashing.sha256("forged")
                + "' WHERE run_id = '" + run + "' AND seq = 3");

        assertBroken(log.verify(run), 3, Reason.LINK_MISMATCH, 2);
    }

    @Test
    void verifyCatchesDeletedMiddleEvent() throws SQLException {
        EventLog log = newLog();
        String run = runWithEvents(log, 4);
        TestDb.asOwnerBypassingTriggers("DELETE FROM events WHERE run_id = '" + run + "' AND seq = 2");

        assertBroken(log.verify(run), 2, Reason.SEQ_GAP, 1);
    }

    @Test
    void verifyCatchesTruncatedTail() throws SQLException {
        EventLog log = newLog();
        String run = runWithEvents(log, 4);
        TestDb.asOwnerBypassingTriggers("DELETE FROM events WHERE run_id = '" + run + "' AND seq >= 3");

        assertBroken(log.verify(run), 3, Reason.HEAD_MISMATCH, 2);
    }

    @Test
    void corruptBlobIsRejectedOnRead() throws SQLException {
        EventLog log = newLog();
        String hash = log.putBlob(("blob " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));
        TestDb.asOwnerBypassingTriggers("UPDATE blobs SET bytes = 'corrupt'::bytea WHERE sha256 = '" + hash + "'");

        assertThatThrownBy(() -> log.getBlob(hash)).isInstanceOf(IntegrityException.class);
    }

    static void assertBroken(VerifyReport report, long seq, Reason reason, long eventsChecked) {
        assertThat(report).isInstanceOfSatisfying(Broken.class, b -> {
            assertThat(b.seq()).isEqualTo(seq);
            assertThat(b.reason()).isEqualTo(reason);
            assertThat(b.eventsChecked()).isEqualTo(eventsChecked);
        });
    }
}
