package dev.marshal.run;

import dev.marshal.engine.Command;
import dev.marshal.engine.EngineEvent;

/**
 * Performs the side effects the scheduler asks for. Implementations are blocking and called on
 * virtual threads; the orchestrator owns ordering, logging and idempotency.
 */
public interface NodeExecutor {

    /** Run one node attempt to completion; return NodeSucceeded or NodeFailed. Never throws for node-level failure. */
    EngineEvent start(Command.StartNode cmd);

    /** Restore the checkpoint taken before the attempt; return CompensationDone or CompensationFailed. */
    EngineEvent compensate(Command.Compensate cmd);

    /** Best-effort cancellation of a running attempt (its late result will be ignored as stale). */
    void cancel(Command.CancelNode cmd);

    /** Open a durable approval request (ticket comment, signed-approval request). Does not wait. */
    void requestApproval(Command.RequestApproval cmd);

    /** A node needs a human: record it where humans look (ticket comment). */
    void escalate(Command.Escalate cmd);

    /**
     * Translate a non-engine log record into an engine event, e.g. a signed approval decision written
     * by another process becomes ApprovalGranted for the node it was bound to.
     */
    default java.util.Optional<EngineEvent> translate(dev.marshal.store.Event stored) {
        return java.util.Optional.empty();
    }

    /** Called when the loop is idle and on start: time-based facts such as an approval expiring. */
    default java.util.List<EngineEvent> poll(dev.marshal.engine.RunState state) {
        return java.util.List.of();
    }

    /** Hook for engine events the orchestrator appends after a success (e.g. a validated task splice). */
    default java.util.List<EngineEvent> afterSuccess(EngineEvent.NodeSucceeded e, dev.marshal.engine.RunState state) {
        return java.util.List.of();
    }
}
