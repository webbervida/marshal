package dev.marshal.engine;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Node lifecycle. Transitions are defined by {@link #ALLOWED}; anything else is a programming error
 * and throws, so an illegal transition can never be silently recorded.
 */
public enum NodeStatus {
    PENDING,
    RUNNING,
    RETRY_WAIT,
    AWAITING_APPROVAL,
    COMPENSATING,
    SUCCEEDED,
    SKIPPED,
    ESCALATED,
    CANCELLED,
    FAILED,
    STOPPED_SAFE;

    private static final Map<NodeStatus, Set<NodeStatus>> ALLOWED = Map.ofEntries(
            Map.entry(PENDING, EnumSet.of(RUNNING, AWAITING_APPROVAL, SKIPPED, CANCELLED, STOPPED_SAFE)),
            Map.entry(RUNNING, EnumSet.of(SUCCEEDED, COMPENSATING, FAILED, CANCELLED, ESCALATED)),
            Map.entry(COMPENSATING, EnumSet.of(RETRY_WAIT, ESCALATED, FAILED, CANCELLED, STOPPED_SAFE)),
            Map.entry(RETRY_WAIT, EnumSet.of(RUNNING, CANCELLED, STOPPED_SAFE)),
            Map.entry(AWAITING_APPROVAL, EnumSet.of(SUCCEEDED, FAILED, CANCELLED, STOPPED_SAFE)),
            // Terminal-for-this-version states may be reset to PENDING by rework or re-plan (a new version).
            Map.entry(SUCCEEDED, EnumSet.of(PENDING)),
            Map.entry(SKIPPED, EnumSet.of(PENDING)),
            Map.entry(FAILED, EnumSet.of(PENDING, ESCALATED)),
            Map.entry(CANCELLED, EnumSet.of(PENDING, STOPPED_SAFE)),
            Map.entry(ESCALATED, EnumSet.of(PENDING, CANCELLED, STOPPED_SAFE)),
            Map.entry(STOPPED_SAFE, EnumSet.of(PENDING, RETRY_WAIT)));

    public boolean canMoveTo(NodeStatus next) {
        return ALLOWED.get(this).contains(next);
    }

    /** Settled for the purpose of dependency resolution. */
    public boolean satisfied() {
        return this == SUCCEEDED || this == SKIPPED;
    }

    public boolean active() {
        return this == RUNNING || this == COMPENSATING;
    }
}
