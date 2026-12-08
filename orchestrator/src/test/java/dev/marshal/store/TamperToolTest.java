package dev.marshal.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.store.VerifyReport.Reason;
import dev.marshal.util.Json;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The tamper demo, as tests: the chain catches an in-place edit, but a full rewrite by someone
 * with owner rights verifies cleanly. Only an external anchor of the head hash can catch that.
 */
class TamperToolTest {

    private final ConnectionFactory db = TestDb.migrated();
    private final EventLog log = new JdbcEventLog(db);
    private final JsonNode forged = Json.tree(Map.of("approved", true, "by", "human:mallory"));

    private String runWith(int n) {
        String run = "run-" + UUID.randomUUID();
        for (int i = 0; i < n; i++) {
            log.append(NewEvent.of(run, "orchestrator", "t", Json.tree(Map.of("i", i))));
        }
        return run;
    }

    @Test
    void naiveEditIsCaughtByVerify() throws SQLException {
        String run = runWith(5);
        try (Connection owner = db.open()) {
            TamperTool.naiveEdit(owner, run, 3, forged);
        }

        assertThat(log.read(run).get(2).payload()).isEqualTo(forged);
        JdbcEventLogTest.assertBroken(log.verify(run), 3, Reason.PAYLOAD_HASH_MISMATCH, 2);
    }

    @Test
    void fullRewritePassesVerifyButChangesTheHead() throws SQLException {
        String run = runWith(5);
        List<Event> before = log.read(run);
        try (Connection owner = db.open()) {
            TamperTool.fullRewrite(owner, run, 3, forged);
        }
        List<Event> after = log.read(run);

        assertThat(log.verify(run).ok()).isTrue();
        assertThat(after.get(2).payload()).isEqualTo(forged);
        assertThat(after.subList(0, 2)).isEqualTo(before.subList(0, 2));
        for (int i = 2; i < 5; i++) {
            assertThat(after.get(i).hash()).isNotEqualTo(before.get(i).hash());
        }
        // The only evidence left: the head hash differs from any copy anchored before the attack.
        assertThat(log.head(run).orElseThrow().hash())
                .isNotEqualTo(before.getLast().hash());
    }

    @Test
    void appendsContinueOnTheForgedChain() throws SQLException {
        String run = runWith(3);
        try (Connection owner = db.open()) {
            TamperTool.fullRewrite(owner, run, 1, forged);
        }
        Event next = log.append(NewEvent.of(run, "orchestrator", "t", forged));

        assertThat(next.prevHash()).isEqualTo(log.read(run).get(2).hash());
        assertThat(log.verify(run).ok()).isTrue();
    }
}
