package dev.marshal.store;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.util.Json;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Objects;

/**
 * DEMO AND TEST SUPPORT ONLY: simulates an attacker who holds table-owner rights on the event
 * store. It exists to demonstrate the limits of the hash chain, never to repair data.
 *
 * <p>Both attacks bypass the append-only triggers the only way the schema allows: by disabling
 * them as the table owner, inside the attack's own transaction, and re-enabling them before
 * commit (so no other session ever observes them disabled). An application role with only INSERT and
 * SELECT cannot do this; in this demo the application connects as the owner, so it could.
 *
 * <ul>
 *   <li>{@link #naiveEdit}: changes one payload in place. {@link EventLog#verify} reports {@code
 *       PAYLOAD_HASH_MISMATCH}.
 *   <li>{@link #fullRewrite}: changes one payload and recomputes every subsequent hash and the run
 *       head. {@link EventLog#verify} passes. Only an external anchor of the head hash catches it.
 * </ul>
 */
public final class TamperTool {
    private TamperTool() {}

    /** Replaces the payload of event {@code seq} without touching any hash. */
    public static void naiveEdit(Connection owner, String runId, long seq, JsonNode newPayload) {
        String canonical = Json.canonical(Objects.requireNonNull(newPayload, "newPayload"));
        withTriggersDisabled(owner, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE events SET payload = ?::jsonb, payload_canonical = ? WHERE run_id = ? AND seq = ?")) {
                ps.setString(1, canonical);
                ps.setString(2, canonical);
                ps.setString(3, runId);
                ps.setLong(4, seq);
                requireOneRow(ps.executeUpdate(), runId, seq);
            }
        });
    }

    /** Replaces the payload of event {@code seq} and re-forges the rest of the chain to match. */
    public static void fullRewrite(Connection owner, String runId, long seq, JsonNode newPayload) {
        Objects.requireNonNull(newPayload, "newPayload");
        withTriggersDisabled(owner, c -> {
            List<StoredEvent> tail = EventRows.selectAfter(c, runId, seq - 1);
            if (tail.isEmpty() || tail.getFirst().event().seq() != seq) {
                throw new IllegalArgumentException("run " + runId + " has no event " + seq);
            }
            String prevHash = tail.getFirst().event().prevHash();
            for (StoredEvent original : tail) {
                Event e = original.event();
                NewEvent content = new NewEvent(
                        e.runId(),
                        e.nodeId(),
                        e.attempt(),
                        e.actor(),
                        e.type(),
                        e.seq() == seq ? newPayload : e.payload(),
                        e.modelId(),
                        e.promptHash(),
                        e.provenance());
                StoredEvent forged = StoredEvent.seal(content, e.seq(), e.at(), prevHash);
                overwrite(c, forged);
                prevHash = forged.event().hash();
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE run_heads SET hash = ? WHERE run_id = ?")) {
                ps.setString(1, prevHash);
                ps.setString(2, runId);
                ps.executeUpdate();
            }
        });
    }

    private static void overwrite(Connection c, StoredEvent forged) throws SQLException {
        Event e = forged.event();
        try (PreparedStatement ps = c.prepareStatement("UPDATE events SET payload = ?::jsonb, payload_canonical = ?,"
                + " payload_hash = ?, prev_hash = ?, hash = ? WHERE run_id = ? AND seq = ?")) {
            ps.setString(1, forged.payloadCanonical());
            ps.setString(2, forged.payloadCanonical());
            ps.setString(3, e.payloadHash());
            ps.setString(4, e.prevHash());
            ps.setString(5, e.hash());
            ps.setString(6, e.runId());
            ps.setLong(7, e.seq());
            requireOneRow(ps.executeUpdate(), e.runId(), e.seq());
        }
    }

    @FunctionalInterface
    private interface Attack {
        void run(Connection c) throws SQLException;
    }

    private static void withTriggersDisabled(Connection owner, Attack attack) {
        Sql.inTransaction(owner, Connection.TRANSACTION_READ_COMMITTED, c -> {
            try (Statement s = c.createStatement()) {
                s.execute("ALTER TABLE events DISABLE TRIGGER USER");
                attack.run(c);
                s.execute("ALTER TABLE events ENABLE TRIGGER USER");
            }
            return null;
        });
    }

    private static void requireOneRow(int updated, String runId, long seq) {
        if (updated != 1) {
            throw new IllegalArgumentException("run " + runId + " has no event " + seq);
        }
    }
}
