package dev.marshal.store;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * One entry in a run's hash chain, as assigned by an {@link EventLog}.
 *
 * <p>Chain invariants, checked by {@link EventLog#verify(String)} rather than by this constructor
 * so that a tampered record can still be represented and reported:
 *
 * <ul>
 *   <li>{@code seq} is 1 for a run's first event and grows by exactly 1;
 *   <li>{@code payloadHash} is the SHA-256 of the payload's canonical JSON;
 *   <li>{@code prevHash} is {@link #GENESIS_HASH} for seq 1, else the {@code hash} of seq - 1;
 *   <li>{@code hash} equals {@link #computeHash()}: the SHA-256 of the canonical JSON of every
 *       other field except {@code payload} itself (which {@code payloadHash} stands for).
 * </ul>
 *
 * <p>The constructor enforces only shape: required fields present, hashes well-formed, and {@code
 * at} in UTC with at most microsecond precision so that it round-trips through Postgres exactly.
 */
public record Event(
        long seq,
        Instant at,
        String runId,
        String nodeId,
        int attempt,
        String actor,
        String type,
        JsonNode payload,
        String payloadHash,
        String modelId,
        String promptHash,
        Provenance provenance,
        String prevHash,
        String hash) {

    /** {@code prevHash} of every run's first event. */
    public static final String GENESIS_HASH = "0".repeat(64);

    public Event {
        if (seq < 1) {
            throw new IllegalArgumentException("seq must be >= 1: " + seq);
        }
        Objects.requireNonNull(at, "at");
        if (!at.equals(at.truncatedTo(ChronoUnit.MICROS))) {
            throw new IllegalArgumentException("at must have microsecond precision: " + at);
        }
        Checks.nonBlank(runId, "runId");
        if (attempt < 0) {
            throw new IllegalArgumentException("attempt must be >= 0: " + attempt);
        }
        Checks.nonBlank(actor, "actor");
        Checks.nonBlank(type, "type");
        payload = Objects.requireNonNull(payload, "payload").deepCopy();
        Checks.sha256Hex(payloadHash, "payloadHash");
        Checks.optionalSha256Hex(promptHash, "promptHash");
        Objects.requireNonNull(provenance, "provenance");
        Checks.sha256Hex(prevHash, "prevHash");
        Checks.sha256Hex(hash, "hash");
    }

    /** Returns a copy of the payload, because {@link JsonNode} is mutable. */
    @Override
    public JsonNode payload() {
        return payload.deepCopy();
    }

    /** Recomputes the chain hash from this event's fields. Equals {@link #hash()} iff untampered. */
    public String computeHash() {
        return Hashing.sha256(header(
                seq, at, runId, nodeId, attempt, actor, type, payloadHash, modelId, promptHash, provenance, prevHash));
    }

    /** Builds the event at {@code seq}, hashing {@code payloadHash} computed by the caller. */
    static Event seal(NewEvent e, long seq, Instant at, String payloadHash, String prevHash) {
        String hash = Hashing.sha256(header(
                seq,
                at,
                e.runId(),
                e.nodeId(),
                e.attempt(),
                e.actor(),
                e.type(),
                payloadHash,
                e.modelId(),
                e.promptHash(),
                e.provenance(),
                prevHash));
        return new Event(
                seq,
                at,
                e.runId(),
                e.nodeId(),
                e.attempt(),
                e.actor(),
                e.type(),
                e.payload(),
                payloadHash,
                e.modelId(),
                e.promptHash(),
                e.provenance(),
                prevHash,
                hash);
    }

    /** The exact canonical JSON text that {@link #hash()} is the SHA-256 of. Part of the format. */
    static String header(
            long seq,
            Instant at,
            String runId,
            String nodeId,
            int attempt,
            String actor,
            String type,
            String payloadHash,
            String modelId,
            String promptHash,
            Provenance provenance,
            String prevHash) {
        Map<String, Object> h = new TreeMap<>();
        h.put("seq", seq);
        h.put("at", at.toString());
        h.put("runId", runId);
        h.put("nodeId", nodeId);
        h.put("attempt", attempt);
        h.put("actor", actor);
        h.put("type", type);
        h.put("payloadHash", payloadHash);
        h.put("modelId", modelId);
        h.put("promptHash", promptHash);
        h.put("provenance", provenance.wire());
        h.put("prevHash", prevHash);
        return Json.canonical(h);
    }
}
