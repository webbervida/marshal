package dev.marshal.approvals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.marshal.util.Json;
import java.time.Instant;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * A request for a signed decision on one {@link HighImpactAction}, as recorded in the {@code
 * approval.requested} event. Invariants: at least one artifact digest; every hash is SHA-256 hex;
 * the nonce is 32 bytes (64 hex); {@code expiresAt} is after {@code requestedAt}; and the required
 * role is one a real human holds.
 */
public record ApprovalRequest(
        String requestId,
        String runId,
        HighImpactAction action,
        SortedMap<String, String> digests,
        String policyHash,
        String graphHash,
        String nonce,
        Instant requestedAt,
        Instant expiresAt,
        Role requiredRole) {

    private static final Pattern NONCE = Pattern.compile("[0-9a-f]{64}");

    public ApprovalRequest {
        Require.nonBlank(requestId, "requestId");
        Require.nonBlank(runId, "runId");
        Objects.requireNonNull(action, "action");
        Require.digests(digests);
        digests = Collections.unmodifiableSortedMap(new TreeMap<>(digests));
        Require.sha256Hex(policyHash, "policyHash");
        Require.sha256Hex(graphHash, "graphHash");
        if (nonce == null || !NONCE.matcher(nonce).matches()) {
            throw new IllegalArgumentException("nonce must be 32 bytes of lowercase hex: " + nonce);
        }
        Objects.requireNonNull(requestedAt, "requestedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(requestedAt)) {
            throw new IllegalArgumentException("expiresAt must be after requestedAt");
        }
        Objects.requireNonNull(requiredRole, "requiredRole");
        if (!requiredRole.requirable()) {
            throw new IllegalArgumentException("a request cannot require role " + requiredRole);
        }
    }

    /** The {@code approval.requested} event payload. */
    JsonNode toPayload() {
        ObjectNode n = Json.MAPPER.createObjectNode();
        n.put("request_id", requestId);
        n.put("action", action.name());
        n.set("digests", Json.tree(digests));
        n.put("policy_hash", policyHash);
        n.put("graph_hash", graphHash);
        n.put("nonce", nonce);
        n.put("requested_at", requestedAt.toString());
        n.put("expires_at", expiresAt.toString());
        n.put("required_role", requiredRole.name());
        return n;
    }

    /** Inverse of {@link #toPayload()}; throws on any missing or malformed field. */
    static ApprovalRequest fromPayload(String runId, JsonNode n) {
        SortedMap<String, String> digests = new TreeMap<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = field(n, "digests").fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            digests.put(e.getKey(), e.getValue().textValue());
        }
        return new ApprovalRequest(
                text(n, "request_id"),
                runId,
                HighImpactAction.valueOf(text(n, "action")),
                digests,
                text(n, "policy_hash"),
                text(n, "graph_hash"),
                text(n, "nonce"),
                Instant.parse(text(n, "requested_at")),
                Instant.parse(text(n, "expires_at")),
                Role.valueOf(text(n, "required_role")));
    }

    private static JsonNode field(JsonNode n, String name) {
        JsonNode v = n.get(name);
        if (v == null || v.isNull()) {
            throw new IllegalArgumentException("approval.requested lacks " + name);
        }
        return v;
    }

    private static String text(JsonNode n, String name) {
        JsonNode v = field(n, name);
        if (!v.isTextual()) {
            throw new IllegalArgumentException("approval.requested field " + name + " is not text");
        }
        return v.textValue();
    }
}
