package dev.marshal.approvals;

/** What the signer decided. The wire form is part of the signed payload. */
public enum Decision {
    APPROVE("approve"),
    REJECT("reject");

    private final String wire;

    Decision(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    public static Decision fromWire(String wire) {
        for (Decision d : values()) {
            if (d.wire.equals(wire)) {
                return d;
            }
        }
        throw new IllegalArgumentException("unknown decision: " + wire);
    }
}
