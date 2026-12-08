package dev.marshal.engine;

import java.util.Map;

/**
 * Per-node runtime state.
 *
 * @param attempt monotonic attempt counter for this node across all versions; unique per node, so
 *     it doubles as the idempotency key component and lets late results be recognised as stale
 * @param attemptsThisVersion attempts since the node's current version began (bounded by maxAttempts)
 * @param version bumped by rework and re-plan; outputs of older versions are superseded
 */
public record NodeState(
        NodeStatus status,
        int attempt,
        int attemptsThisVersion,
        int version,
        Fallback level,
        String feedback,
        FailureKind lastFailure,
        Map<String, String> outputs) {

    public static NodeState initial() {
        return new NodeState(NodeStatus.PENDING, 0, 0, 1, Fallback.STANDARD, null, null, Map.of());
    }

    NodeState to(NodeStatus next) {
        if (!status.canMoveTo(next)) {
            throw new IllegalStateException("illegal transition " + status + " -> " + next);
        }
        return new NodeState(next, attempt, attemptsThisVersion, version, level, feedback, lastFailure, outputs);
    }

    NodeState started() {
        return new NodeState(
                        status, attempt + 1, attemptsThisVersion + 1, version, level, feedback, lastFailure, outputs)
                .to(NodeStatus.RUNNING);
    }

    /** Human nodes count each approval request as an attempt, so request keys stay unique across versions. */
    NodeState awaitingApproval() {
        return new NodeState(
                        status, attempt + 1, attemptsThisVersion + 1, version, level, feedback, lastFailure, outputs)
                .to(NodeStatus.AWAITING_APPROVAL);
    }

    NodeState failed(FailureKind kind, String fb) {
        return new NodeState(status, attempt, attemptsThisVersion, version, level, fb, kind, outputs);
    }

    NodeState succeeded(Map<String, String> out) {
        return new NodeState(
                        status, attempt, attemptsThisVersion, version, level, feedback, lastFailure, Map.copyOf(out))
                .to(NodeStatus.SUCCEEDED);
    }

    NodeState withLevel(Fallback l) {
        return new NodeState(status, attempt, attemptsThisVersion, version, l, feedback, lastFailure, outputs);
    }

    /** New version: back to PENDING with fresh attempt budget, keeping the monotonic attempt counter. */
    NodeState newVersion(Fallback l, String fb) {
        NodeState s = this;
        if (s.status == NodeStatus.RUNNING
                || s.status == NodeStatus.COMPENSATING
                || s.status == NodeStatus.AWAITING_APPROVAL
                || s.status == NodeStatus.RETRY_WAIT) {
            s = s.to(NodeStatus.CANCELLED);
        }
        if (s.status != NodeStatus.PENDING) {
            s = s.to(NodeStatus.PENDING);
        }
        return new NodeState(NodeStatus.PENDING, s.attempt, 0, s.version + 1, l, fb, null, Map.of());
    }
}
