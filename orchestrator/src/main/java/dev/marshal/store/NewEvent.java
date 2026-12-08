package dev.marshal.store;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;

/**
 * What a caller asks the log to record. The log assigns {@code seq}, {@code at} and all hashes.
 *
 * <p>Start with {@link #of(String, String, String, JsonNode)} and refine with the {@code with*}
 * methods. {@code attempt} is 0 for events that are not tied to a node attempt.
 *
 * @param actor who acted, e.g. {@code agent:implementer}, {@code human:will}, {@code orchestrator}
 * @param promptHash SHA-256 hex of the prompt sent to {@code modelId}, or null
 */
public record NewEvent(
        String runId,
        String nodeId,
        int attempt,
        String actor,
        String type,
        JsonNode payload,
        String modelId,
        String promptHash,
        Provenance provenance) {

    public NewEvent {
        Checks.nonBlank(runId, "runId");
        Checks.optionalNonBlank(nodeId, "nodeId");
        if (attempt < 0) {
            throw new IllegalArgumentException("attempt must be >= 0: " + attempt);
        }
        Checks.nonBlank(actor, "actor");
        Checks.nonBlank(type, "type");
        payload = Objects.requireNonNull(payload, "payload").deepCopy();
        Checks.optionalNonBlank(modelId, "modelId");
        Checks.optionalSha256Hex(promptHash, "promptHash");
        Objects.requireNonNull(provenance, "provenance");
    }

    /** A live, run-level event (no node, attempt 0, no model). */
    public static NewEvent of(String runId, String actor, String type, JsonNode payload) {
        return new NewEvent(runId, null, 0, actor, type, payload, null, null, Provenance.LIVE);
    }

    /** Returns a copy of the payload, because {@link JsonNode} is mutable. */
    @Override
    public JsonNode payload() {
        return payload.deepCopy();
    }

    public NewEvent withNode(String nodeId) {
        return new NewEvent(runId, nodeId, attempt, actor, type, payload, modelId, promptHash, provenance);
    }

    public NewEvent withAttempt(int attempt) {
        return new NewEvent(runId, nodeId, attempt, actor, type, payload, modelId, promptHash, provenance);
    }

    public NewEvent withModel(String modelId) {
        return new NewEvent(runId, nodeId, attempt, actor, type, payload, modelId, promptHash, provenance);
    }

    public NewEvent withPromptHash(String promptHash) {
        return new NewEvent(runId, nodeId, attempt, actor, type, payload, modelId, promptHash, provenance);
    }

    public NewEvent withProvenance(Provenance provenance) {
        return new NewEvent(runId, nodeId, attempt, actor, type, payload, modelId, promptHash, provenance);
    }
}
