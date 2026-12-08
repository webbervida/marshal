package dev.marshal.store;

import dev.marshal.util.Hashing;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link EventLog} on PostgreSQL 14+. Expects {@link Schema#migrate} to have been applied.
 *
 * <p>Append serialises per run by locking that run's {@code run_heads} row ({@code SELECT ... FOR
 * UPDATE}) for the whole transaction; the primary key on {@code (run_id, seq)} is a second line of
 * defence against a fork. The database itself rejects UPDATE, DELETE and TRUNCATE of events and
 * blobs. Every call opens and closes its own connection.
 */
public final class JdbcEventLog implements EventLog {

    private final ConnectionFactory db;
    private final Clock clock;

    public JdbcEventLog(ConnectionFactory db) {
        this(db, Clock.systemUTC());
    }

    /** @param clock source of event timestamps; truncated to microseconds, Postgres's precision */
    public JdbcEventLog(ConnectionFactory db, Clock clock) {
        this.db = Objects.requireNonNull(db, "db");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Event append(NewEvent event) {
        Objects.requireNonNull(event, "event");
        return transaction(Connection.TRANSACTION_READ_COMMITTED, c -> {
            RunHead head = lockHead(c, event.runId());
            Instant at = clock.instant().truncatedTo(ChronoUnit.MICROS);
            StoredEvent stored = StoredEvent.seal(event, head.seq() + 1, at, head.hash());
            EventRows.insert(c, stored);
            try (PreparedStatement ps = c.prepareStatement("UPDATE run_heads SET seq = ?, hash = ? WHERE run_id = ?")) {
                ps.setLong(1, stored.event().seq());
                ps.setString(2, stored.event().hash());
                ps.setString(3, event.runId());
                ps.executeUpdate();
            }
            return stored.event();
        });
    }

    @Override
    public List<Event> read(String runId) {
        return readAfter(runId, 0);
    }

    @Override
    public List<Event> readAfter(String runId, long afterSeq) {
        if (afterSeq < 0) {
            throw new IllegalArgumentException("afterSeq must be >= 0: " + afterSeq);
        }
        return transaction(
                Connection.TRANSACTION_READ_COMMITTED,
                c -> EventRows.selectAfter(c, runId, afterSeq).stream()
                        .map(StoredEvent::event)
                        .toList());
    }

    @Override
    public List<String> runs() {
        return transaction(Connection.TRANSACTION_READ_COMMITTED, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT run_id FROM events ORDER BY run_id");
                    ResultSet rs = ps.executeQuery()) {
                List<String> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
                return out;
            }
        });
    }

    @Override
    public Optional<Event> head(String runId) {
        return transaction(
                Connection.TRANSACTION_READ_COMMITTED,
                c -> EventRows.selectLast(c, runId).map(StoredEvent::event));
    }

    /** Reads events and the run head from one snapshot, so a concurrent append cannot skew them. */
    @Override
    public VerifyReport verify(String runId) {
        return transaction(
                Connection.TRANSACTION_REPEATABLE_READ,
                c -> ChainVerifier.verify(runId, EventRows.selectAfter(c, runId, 0), readHead(c, runId)));
    }

    @Override
    public String putBlob(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        String hash = Hashing.sha256(bytes);
        transaction(Connection.TRANSACTION_READ_COMMITTED, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO blobs (sha256, bytes) VALUES (?, ?) ON CONFLICT (sha256) DO NOTHING")) {
                ps.setString(1, hash);
                ps.setBytes(2, bytes);
                return ps.executeUpdate();
            }
        });
        return hash;
    }

    @Override
    public Optional<byte[]> getBlob(String sha256) {
        Checks.sha256Hex(sha256, "sha256");
        Optional<byte[]> bytes = transaction(Connection.TRANSACTION_READ_COMMITTED, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT bytes FROM blobs WHERE sha256 = ?")) {
                ps.setString(1, sha256);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(rs.getBytes(1)) : Optional.<byte[]>empty();
                }
            }
        });
        if (bytes.isPresent() && !Hashing.sha256(bytes.get()).equals(sha256)) {
            throw new IntegrityException("blob " + sha256 + " does not match its content hash");
        }
        return bytes;
    }

    /** Creates the run's head row if absent, then locks it until the transaction ends. */
    private static RunHead lockHead(Connection c, String runId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO run_heads (run_id, seq, hash) VALUES (?, 0, ?) ON CONFLICT (run_id) DO NOTHING")) {
            ps.setString(1, runId);
            ps.setString(2, Event.GENESIS_HASH);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT seq, hash FROM run_heads WHERE run_id = ? FOR UPDATE")) {
            ps.setString(1, runId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("run head vanished while locking run " + runId);
                }
                return new RunHead(rs.getLong(1), rs.getString(2));
            }
        }
    }

    private static RunHead readHead(Connection c, String runId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT seq, hash FROM run_heads WHERE run_id = ?")) {
            ps.setString(1, runId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new RunHead(rs.getLong(1), rs.getString(2)) : null;
            }
        }
    }

    private <T> T transaction(int isolation, Sql.Work<T> work) {
        try (Connection c = db.open()) {
            return Sql.inTransaction(c, isolation, work);
        } catch (SQLException e) {
            throw new StoreException("cannot open or close a database connection: " + e.getMessage(), e);
        }
    }
}
