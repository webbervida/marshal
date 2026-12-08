package dev.marshal.store;

import java.util.List;
import java.util.Optional;

/**
 * An append-only, per-run hash-chained event log plus a content-addressed blob store.
 *
 * <p>Implementations guarantee that concurrent {@link #append} calls for the same run are
 * serialised: every run's chain is gapless (seq 1..n) and never forks. Appends to different runs
 * do not contend. Nothing that has been appended is ever changed or removed through this
 * interface.
 */
public interface EventLog {

    /** Atomically assigns seq, timestamp and hashes, records the event, and returns it. */
    Event append(NewEvent event);

    /** All events of {@code runId} ordered by seq; empty for an unknown run. */
    List<Event> read(String runId);

    /** Events of {@code runId} with seq strictly greater than {@code afterSeq}, ordered by seq. */
    List<Event> readAfter(String runId, long afterSeq);

    /** Ids of every run with at least one event, sorted. */
    List<String> runs();

    /** The last event of {@code runId}, if any. */
    Optional<Event> head(String runId);

    /**
     * Recomputes the run's chain from stored data and reports the first break. A run with no
     * events and no recorded head verifies trivially. A clean report proves only that no one
     * edited the chain <em>without recomputing it</em>; see the package documentation.
     */
    VerifyReport verify(String runId);

    /** Stores {@code bytes} under their SHA-256 hex and returns it. Idempotent. */
    String putBlob(byte[] bytes);

    /**
     * The bytes stored under {@code sha256}, if any.
     *
     * @throws IntegrityException if the stored bytes do not hash to {@code sha256}
     * @throws IllegalArgumentException if {@code sha256} is not 64 lowercase hex characters
     */
    Optional<byte[]> getBlob(String sha256);
}
