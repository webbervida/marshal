package dev.marshal.approvals;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.util.Json;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Exactly what a principal signs. {@link #canonicalBytes()} is the signed message: the canonical
 * JSON (sorted keys, no whitespace) of {@code action, digests, policy_hash, graph_hash, run_id,
 * request_id, nonce, utc_time, decision, reason, principal}. Changing any field, including the
 * reason, invalidates the signature. {@code utcTime} has whole-second precision.
 */
public record ApprovalPayload(
        HighImpactAction action,
        SortedMap<String, String> digests,
        String policyHash,
        String graphHash,
        String runId,
        String requestId,
        String nonce,
        Instant utcTime,
        Decision decision,
        String reason,
        String principal) {

    public ApprovalPayload {
        Objects.requireNonNull(action, "action");
        Require.digests(digests);
        digests = Collections.unmodifiableSortedMap(new TreeMap<>(digests));
        Require.sha256Hex(policyHash, "policyHash");
        Require.sha256Hex(graphHash, "graphHash");
        Require.nonBlank(runId, "runId");
        Require.nonBlank(requestId, "requestId");
        Require.nonBlank(nonce, "nonce");
        utcTime = Objects.requireNonNull(utcTime, "utcTime").truncatedTo(ChronoUnit.SECONDS);
        Objects.requireNonNull(decision, "decision");
        Objects.requireNonNull(reason, "reason");
        if (decision == Decision.REJECT && reason.isBlank()) {
            throw new IllegalArgumentException("a rejection must give a reason");
        }
        Require.principal(principal);
    }

    /** The payload that decides {@code request} as it was recorded. */
    public static ApprovalPayload forRequest(
            ApprovalRequest request, Decision decision, String reason, String principal, Instant utcTime) {
        return new ApprovalPayload(
                request.action(),
                request.digests(),
                request.policyHash(),
                request.graphHash(),
                request.runId(),
                request.requestId(),
                request.nonce(),
                utcTime,
                decision,
                reason,
                principal);
    }

    /** The exact bytes that are signed and verified. */
    public byte[] canonicalBytes() {
        return Json.canonicalBytes(toJson());
    }

    /** The payload as a JSON object with the signed (snake_case) field names. */
    public JsonNode toJson() {
        Map<String, Object> m = new TreeMap<>();
        m.put("action", action.name());
        m.put("digests", digests);
        m.put("policy_hash", policyHash);
        m.put("graph_hash", graphHash);
        m.put("run_id", runId);
        m.put("request_id", requestId);
        m.put("nonce", nonce);
        m.put("utc_time", utcTime.toString());
        m.put("decision", decision.wire());
        m.put("reason", reason);
        m.put("principal", principal);
        return Json.tree(m);
    }
}
