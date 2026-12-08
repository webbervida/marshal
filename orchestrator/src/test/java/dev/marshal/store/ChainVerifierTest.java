package dev.marshal.store;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.store.VerifyReport.Reason;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Each tamper type, against the verifier directly (no database). */
class ChainVerifierTest {
    private static final String RUN = "run-1";
    private static final Instant AT = Instant.parse("2026-12-03T00:00:00.000001Z");

    private static List<StoredEvent> chain(int n) {
        List<StoredEvent> out = new ArrayList<>();
        String prev = Event.GENESIS_HASH;
        for (int i = 1; i <= n; i++) {
            StoredEvent s =
                    StoredEvent.seal(NewEvent.of(RUN, "orchestrator", "t", Json.tree(Map.of("i", i))), i, AT, prev);
            out.add(s);
            prev = s.event().hash();
        }
        return out;
    }

    private static RunHead headOf(List<StoredEvent> events) {
        return RunHead.of(events.getLast().event());
    }

    /** A copy of {@code e} with some fields replaced but the recorded hashes left as they were. */
    private static Event edited(Event e, String actor, String prevHash) {
        return new Event(
                e.seq(),
                e.at(),
                e.runId(),
                e.nodeId(),
                e.attempt(),
                actor,
                e.type(),
                e.payload(),
                e.payloadHash(),
                e.modelId(),
                e.promptHash(),
                e.provenance(),
                prevHash,
                e.hash());
    }

    @Test
    void intactChainVerifies() {
        List<StoredEvent> events = chain(3);
        assertThat(ChainVerifier.verify(RUN, events, headOf(events))).isEqualTo(new VerifyReport.Intact(RUN, 3));
    }

    @Test
    void payloadEdit() {
        List<StoredEvent> events = chain(3);
        events.set(1, new StoredEvent(events.get(1).event(), "{\"i\":99}"));
        JdbcEventLogTest.assertBroken(
                ChainVerifier.verify(RUN, events, headOf(events)), 2, Reason.PAYLOAD_HASH_MISMATCH, 1);
    }

    @Test
    void headerEdit() {
        List<StoredEvent> events = chain(3);
        Event e = events.get(1).event();
        events.set(
                1,
                new StoredEvent(
                        edited(e, "human:mallory", e.prevHash()), events.get(1).payloadCanonical()));
        JdbcEventLogTest.assertBroken(ChainVerifier.verify(RUN, events, headOf(events)), 2, Reason.HASH_MISMATCH, 1);
    }

    @Test
    void linkEdit() {
        List<StoredEvent> events = chain(3);
        Event e = events.get(2).event();
        events.set(
                2,
                new StoredEvent(
                        edited(e, e.actor(), Hashing.sha256("x")), events.get(2).payloadCanonical()));
        JdbcEventLogTest.assertBroken(ChainVerifier.verify(RUN, events, headOf(events)), 3, Reason.LINK_MISMATCH, 2);
    }

    @Test
    void seqGap() {
        List<StoredEvent> events = chain(4);
        RunHead head = headOf(events);
        events.remove(1);
        JdbcEventLogTest.assertBroken(ChainVerifier.verify(RUN, events, head), 2, Reason.SEQ_GAP, 1);
    }

    @Test
    void truncatedTail() {
        List<StoredEvent> events = chain(4);
        RunHead head = headOf(events);
        JdbcEventLogTest.assertBroken(
                ChainVerifier.verify(RUN, events.subList(0, 2), head), 3, Reason.HEAD_MISMATCH, 2);
    }

    @Test
    void eventsWithoutAHead() {
        JdbcEventLogTest.assertBroken(ChainVerifier.verify(RUN, chain(2), null), 1, Reason.HEAD_MISMATCH, 2);
    }
}
