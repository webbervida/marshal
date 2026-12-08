package dev.marshal.store;

import dev.marshal.util.Json;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Mapping between {@link StoredEvent} and rows of the {@code events} table. */
final class EventRows {
    private EventRows() {}

    private static final String COLUMNS = "seq, at, run_id, node_id, attempt, actor, type, payload_canonical,"
            + " payload_hash, model_id, prompt_hash, provenance, prev_hash, hash";

    static void insert(Connection c, StoredEvent stored) throws SQLException {
        Event e = stored.event();
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO events (" + COLUMNS + ", payload)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)")) {
            ps.setLong(1, e.seq());
            ps.setObject(2, OffsetDateTime.ofInstant(e.at(), ZoneOffset.UTC));
            ps.setString(3, e.runId());
            ps.setString(4, e.nodeId());
            ps.setInt(5, e.attempt());
            ps.setString(6, e.actor());
            ps.setString(7, e.type());
            ps.setString(8, stored.payloadCanonical());
            ps.setString(9, e.payloadHash());
            ps.setString(10, e.modelId());
            ps.setString(11, e.promptHash());
            ps.setString(12, e.provenance().wire());
            ps.setString(13, e.prevHash());
            ps.setString(14, e.hash());
            ps.setString(15, stored.payloadCanonical());
            ps.executeUpdate();
        }
    }

    /** Events of {@code runId} with seq greater than {@code afterSeq}, ordered by seq. */
    static List<StoredEvent> selectAfter(Connection c, String runId, long afterSeq) throws SQLException {
        try (PreparedStatement ps =
                c.prepareStatement("SELECT " + COLUMNS + " FROM events WHERE run_id = ? AND seq > ? ORDER BY seq")) {
            ps.setString(1, runId);
            ps.setLong(2, afterSeq);
            try (ResultSet rs = ps.executeQuery()) {
                List<StoredEvent> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(map(rs));
                }
                return out;
            }
        }
    }

    static Optional<StoredEvent> selectLast(Connection c, String runId) throws SQLException {
        try (PreparedStatement ps =
                c.prepareStatement("SELECT " + COLUMNS + " FROM events WHERE run_id = ? ORDER BY seq DESC LIMIT 1")) {
            ps.setString(1, runId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    /** The payload is parsed from the canonical text, never from the jsonb projection. */
    private static StoredEvent map(ResultSet rs) throws SQLException {
        String canonical = rs.getString("payload_canonical");
        try {
            Event e = new Event(
                    rs.getLong("seq"),
                    rs.getObject("at", OffsetDateTime.class).toInstant(),
                    rs.getString("run_id"),
                    rs.getString("node_id"),
                    rs.getInt("attempt"),
                    rs.getString("actor"),
                    rs.getString("type"),
                    Json.MAPPER.readTree(canonical),
                    rs.getString("payload_hash"),
                    rs.getString("model_id"),
                    rs.getString("prompt_hash"),
                    Provenance.fromWire(rs.getString("provenance")),
                    rs.getString("prev_hash"),
                    rs.getString("hash"));
            return new StoredEvent(e, canonical);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
