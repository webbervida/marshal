package dev.marshal.store;

/**
 * Outcome of {@link EventLog#verify(String)}. {@code eventsChecked} counts the events that passed
 * every check, i.e. the length of the intact prefix of the chain.
 */
public sealed interface VerifyReport {

    String runId();

    long eventsChecked();

    boolean ok();

    /** Why a chain failed verification. */
    enum Reason {
        /** An event's seq is not its predecessor's + 1 (an event is missing or out of order). */
        SEQ_GAP,
        /** The stored canonical payload does not hash to the event's {@code payloadHash}. */
        PAYLOAD_HASH_MISMATCH,
        /** {@code prevHash} is not the previous event's {@code hash} (or genesis for seq 1). */
        LINK_MISMATCH,
        /** {@code hash} does not match the recomputed hash of the event's header fields. */
        HASH_MISMATCH,
        /** The independently stored run head disagrees with the chain's last event (truncation). */
        HEAD_MISMATCH
    }

    /** Every event checked out. */
    record Intact(String runId, long eventsChecked) implements VerifyReport {
        @Override
        public boolean ok() {
            return true;
        }
    }

    /** The first break found; nothing after {@code seq} was trusted or checked. */
    record Broken(String runId, long eventsChecked, long seq, Reason reason, String detail) implements VerifyReport {
        @Override
        public boolean ok() {
            return false;
        }
    }
}
