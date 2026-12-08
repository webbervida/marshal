package dev.marshal.metrics;

import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.NodeStatus;
import java.time.Instant;

/**
 * A maximal stretch during which one node stayed in one status within one attempt, exactly as the
 * scheduler's fold saw it. Spans never overlap for the same node. Status changes that begin and end
 * inside a single scheduler step (e.g. CANCELLED then PENDING during rework) take no time and
 * produce no span; PENDING produces none either.
 *
 * @param to when the span ended, or {@link RunHistory#replayedTo()} while {@code endedBy} is null
 * @param endSeq seq of the event that ended the span; 0 while open
 * @param endedBy the engine event whose application ended the span; null while the span is open
 */
public record StatusSpan(
        String node,
        int attempt,
        NodeStatus status,
        Instant from,
        Instant to,
        long startSeq,
        long endSeq,
        EngineEvent endedBy) {

    public boolean open() {
        return endedBy == null;
    }

    public Window window() {
        return new Window(from, to);
    }
}
