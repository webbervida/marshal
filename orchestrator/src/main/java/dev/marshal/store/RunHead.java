package dev.marshal.store;

/**
 * The tip of a run's chain: last seq and its hash. A run with no events has {@link #EMPTY}, whose
 * hash is {@link Event#GENESIS_HASH}, so the next event's {@code prevHash} is always {@code hash()}.
 */
record RunHead(long seq, String hash) {
    static final RunHead EMPTY = new RunHead(0, Event.GENESIS_HASH);

    RunHead {
        if (seq < 0) {
            throw new IllegalArgumentException("seq must be >= 0: " + seq);
        }
        Checks.sha256Hex(hash, "hash");
    }

    static RunHead of(Event e) {
        return new RunHead(e.seq(), e.hash());
    }
}
