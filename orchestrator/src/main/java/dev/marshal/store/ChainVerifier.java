package dev.marshal.store;

import dev.marshal.store.VerifyReport.Broken;
import dev.marshal.store.VerifyReport.Intact;
import dev.marshal.store.VerifyReport.Reason;
import dev.marshal.util.Hashing;
import java.util.List;

/** The one implementation of chain verification, shared by every {@link EventLog}. */
final class ChainVerifier {
    private ChainVerifier() {}

    /**
     * @param events the run's events in the order storage returned them (by seq)
     * @param recordedHead the head stored independently of the events, or null if none is stored
     */
    static VerifyReport verify(String runId, List<StoredEvent> events, RunHead recordedHead) {
        RunHead tip = RunHead.EMPTY;
        for (StoredEvent stored : events) {
            Event e = stored.event();
            long checked = tip.seq();
            if (e.seq() != tip.seq() + 1) {
                return new Broken(
                        runId,
                        checked,
                        tip.seq() + 1,
                        Reason.SEQ_GAP,
                        "expected seq " + (tip.seq() + 1) + ", found " + e.seq());
            }
            String payloadHash = Hashing.sha256(stored.payloadCanonical());
            if (!payloadHash.equals(e.payloadHash())) {
                return new Broken(
                        runId,
                        checked,
                        e.seq(),
                        Reason.PAYLOAD_HASH_MISMATCH,
                        "payload hashes to " + payloadHash + ", event records " + e.payloadHash());
            }
            if (!e.prevHash().equals(tip.hash())) {
                return new Broken(
                        runId,
                        checked,
                        e.seq(),
                        Reason.LINK_MISMATCH,
                        "prevHash " + e.prevHash() + " does not match predecessor hash " + tip.hash());
            }
            String hash = e.computeHash();
            if (!hash.equals(e.hash())) {
                return new Broken(
                        runId,
                        checked,
                        e.seq(),
                        Reason.HASH_MISMATCH,
                        "header hashes to " + hash + ", event records " + e.hash());
            }
            tip = RunHead.of(e);
        }
        RunHead head = recordedHead == null ? RunHead.EMPTY : recordedHead;
        if (!head.equals(tip)) {
            long firstDisagreement = head.seq() == tip.seq() ? tip.seq() : Math.min(head.seq(), tip.seq()) + 1;
            return new Broken(
                    runId,
                    tip.seq(),
                    firstDisagreement,
                    Reason.HEAD_MISMATCH,
                    "run head records seq " + head.seq() + " / " + head.hash() + " but chain ends at seq " + tip.seq()
                            + " / " + tip.hash());
        }
        return new Intact(runId, tip.seq());
    }
}
