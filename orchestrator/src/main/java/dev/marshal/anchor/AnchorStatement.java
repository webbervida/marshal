package dev.marshal.anchor;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.util.Json;
import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * What an anchor attests: "run {@code runId} had head {@code headHash} at {@code seq}", stated at
 * {@code at}. Its {@link #canonicalBytes()} (canonical JSON {@code {at, head_hash, run_id, seq}})
 * are the git tag message and the data whose SHA-256 a TSA timestamps.
 *
 * <p>Run ids are restricted to {@code [A-Za-z0-9][A-Za-z0-9._-]*} so that they are safe as a git
 * ref component and as a directory name.
 */
public record AnchorStatement(String runId, long seq, String headHash, Instant at) {

    private static final Pattern RUN_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

    public AnchorStatement {
        requireAnchorableRunId(runId);
        if (seq < 1) {
            throw new IllegalArgumentException("seq must be >= 1: " + seq);
        }
        if (headHash == null || !SHA256_HEX.matcher(headHash).matches()) {
            throw new IllegalArgumentException("headHash must be 64 lowercase hex characters: " + headHash);
        }
        at = Objects.requireNonNull(at, "at").truncatedTo(ChronoUnit.SECONDS);
    }

    /**
     * Validates that a run id is safe to use in a tag name and a path.
     *
     * @throws IllegalArgumentException unless {@code runId} can be used in a tag name and a path */
    public static String requireAnchorableRunId(String runId) {
        if (runId == null || !RUN_ID.matcher(runId).matches() || runId.contains("..") || runId.endsWith(".lock")) {
            throw new IllegalArgumentException("run id cannot be anchored (use [A-Za-z0-9._-]): " + runId);
        }
        return runId;
    }

    public byte[] canonicalBytes() {
        return Json.canonicalBytes(Map.of("run_id", runId, "seq", seq, "head_hash", headHash, "at", at.toString()));
    }

    /** Parses exactly the canonical form; anything else (extra fields, other formatting) is refused. */
    public static AnchorStatement parse(byte[] bytes) {
        JsonNode n;
        try {
            n = Json.MAPPER.readTree(bytes);
        } catch (IOException e) {
            throw new IllegalArgumentException("anchor statement is not JSON: " + e.getMessage(), e);
        }
        if (n == null
                || !n.path("run_id").isTextual()
                || !n.path("seq").canConvertToLong()
                || !n.path("head_hash").isTextual()
                || !n.path("at").isTextual()) {
            throw new IllegalArgumentException("anchor statement lacks run_id, seq, head_hash or at");
        }
        AnchorStatement s = new AnchorStatement(
                n.get("run_id").textValue(),
                n.get("seq").longValue(),
                n.get("head_hash").textValue(),
                Instant.parse(n.get("at").textValue()));
        if (!Arrays.equals(s.canonicalBytes(), bytes)) {
            throw new IllegalArgumentException("anchor statement is not in canonical form");
        }
        return s;
    }
}
