package dev.marshal.store;

/** Whether an event was produced by a live run or re-emitted while replaying a recorded one. */
public enum Provenance {
    LIVE("live"),
    REPLAY("replay");

    private final String wire;

    Provenance(String wire) {
        this.wire = wire;
    }

    /** The lowercase form that is hashed and stored. */
    public String wire() {
        return wire;
    }

    /** Inverse of {@link #wire()}; rejects anything else. */
    public static Provenance fromWire(String wire) {
        for (Provenance p : values()) {
            if (p.wire.equals(wire)) {
                return p;
            }
        }
        throw new IllegalArgumentException("unknown provenance: " + wire);
    }
}
