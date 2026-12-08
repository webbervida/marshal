package dev.marshal.engine;

import java.time.Duration;

/**
 * Side effects the scheduler asks for. It never performs them itself; the executor does, and
 * reports back with events. Each command carries an idempotency key so a resumed run never repeats
 * an effect whose result is already in the log.
 */
public sealed interface Command {

    String key();

    record StartNode(String runId, String node, int attempt, Fallback level, String feedback) implements Command {
        @Override
        public String key() {
            return runId + ":" + node + ":" + attempt + ":start";
        }
    }

    record ScheduleRetry(String runId, String node, int attempt, Duration delay) implements Command {
        @Override
        public String key() {
            return runId + ":" + node + ":" + attempt + ":retry-timer";
        }
    }

    /**
     * Asks a human to approve the graph.
     *
     * @param graphHash the graph as it is when approval is requested; bound into the signed request */
    record RequestApproval(String runId, String node, int attempt, String graphHash) implements Command {
        @Override
        public String key() {
            return runId + ":" + node + ":" + attempt + ":approval";
        }
    }

    /** Restore the workspace checkpoint taken before this attempt started (saga compensation). */
    record Compensate(String runId, String node, int attempt) implements Command {
        @Override
        public String key() {
            return runId + ":" + node + ":" + attempt + ":compensate";
        }
    }

    record CancelNode(String runId, String node, int attempt, String reason) implements Command {
        @Override
        public String key() {
            return runId + ":" + node + ":" + attempt + ":cancel";
        }
    }

    record Escalate(String runId, String node, int attempt, String reason) implements Command {
        @Override
        public String key() {
            return runId + ":" + node + ":" + attempt + ":escalate";
        }
    }

    record FinishRun(String runId, RunStatus status, String reason) implements Command {
        @Override
        public String key() {
            return runId + ":run:finish:" + status;
        }
    }
}
