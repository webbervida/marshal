package dev.marshal.metrics;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * One attempt of one node as the scheduler accepted it: an execution (the node was RUNNING) or an
 * approval wait (a HUMAN node was AWAITING_APPROVAL). Derived from {@link StatusSpan}s, so duplicate
 * commands and stale results in the log never create or alter an attempt.
 *
 * @param end when the outcome was decided; {@link RunHistory#replayedTo()} while {@link Outcome#IN_PROGRESS}
 * @param detail failure feedback, rejection reason or approving principal; empty if none
 * @param compensated a {@code saga.compensated} record exists for this attempt
 * @param starts {@code engine.NodeStarted} records for this attempt; more than 1 means it was
 *     re-issued after a crash-resume (0 for approval waits)
 * @param sessions distinct agent sessions recorded for this attempt (empty for non-agent nodes)
 */
public record Attempt(
        String node,
        int attempt,
        Phase phase,
        Instant start,
        Instant end,
        Outcome outcome,
        String detail,
        boolean compensated,
        int starts,
        List<AgentSession> sessions) {

    public Attempt {
        sessions = List.copyOf(sessions);
    }

    public enum Phase {
        EXECUTION,
        APPROVAL
    }

    /** For approvals: SUCCEEDED = granted, FAILED = rejected, CANCELLED = expired or stopped. */
    public enum Outcome {
        SUCCEEDED,
        FAILED,
        CANCELLED,
        IN_PROGRESS
    }

    public Duration duration() {
        return Duration.between(start, end);
    }

    public Window window() {
        return new Window(start, end);
    }
}
