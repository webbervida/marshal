package dev.marshal.engine;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Facts the scheduler reacts to. Every one is persisted in the event log before it is applied, so
 * the run state is always a fold over the log.
 */
public sealed interface EngineEvent {

    /** Event type name as stored in the log. */
    default String type() {
        return "engine." + getClass().getSimpleName();
    }

    record RunStarted(String graphHash, Budget budget) implements EngineEvent {}

    record NodeStarted(String node, int attempt, Fallback level) implements EngineEvent {}

    /**
     * A node finished successfully.
     *
     * @param outputs artifact name to content digest
     * @param skip downstream nodes this outcome makes unnecessary (e.g. no clarifying questions)
     */
    record NodeSucceeded(String node, int attempt, Map<String, String> outputs, Set<String> skip, Usage usage)
            implements EngineEvent {
        public NodeSucceeded {
            outputs = Map.copyOf(outputs);
            skip = Set.copyOf(skip);
        }
    }

    /**
     * A node attempt failed.
     *
     * @param dependency the external dependency that failed (for the circuit breaker), or null
     * @param feedback structured, size-bounded feedback for the next attempt
     */
    record NodeFailed(String node, int attempt, FailureKind kind, String dependency, String feedback, Usage usage)
            implements EngineEvent {}

    record CompensationDone(String node, int attempt) implements EngineEvent {}

    record CompensationFailed(String node, int attempt, String reason) implements EngineEvent {}

    record RetryTimerFired(String node, int attempt) implements EngineEvent {}

    record ApprovalGranted(String node, String requestId, String principal) implements EngineEvent {}

    record ApprovalRejected(String node, String requestId, String principal, String reason) implements EngineEvent {}

    record ApprovalExpired(String node, String requestId) implements EngineEvent {}

    /** A human resolves an escalated node: retry it from scratch, or stop the run. */
    record EscalationResolved(String node, boolean retry, String principal, String note) implements EngineEvent {}

    record StopRequested(String reason) implements EngineEvent {}

    /** Resume a STOPPED_SAFE run. */
    record ResumeRequested(String principal) implements EngineEvent {}

    /**
     * The orchestrator applied a re-plan: these nodes get a new version and re-run; everything else
     * is reused. Computed by {@link Replanner}; never proposed directly by an agent.
     */
    record Replanned(String cause, Set<String> invalidated, Set<String> reused, Map<String, String> reqDiff)
            implements EngineEvent {
        public Replanned {
            invalidated = Set.copyOf(invalidated);
            reused = Set.copyOf(reused);
            reqDiff = Map.copyOf(reqDiff);
        }
    }

    /** The validated task DAG replaced a splice placeholder in the implementation stage. */
    record TasksSpliced(String placeholder, List<dev.marshal.graph.NodeSpec> tasks, String newGraphHash)
            implements EngineEvent {
        public TasksSpliced {
            tasks = List.copyOf(tasks);
        }
    }
}
