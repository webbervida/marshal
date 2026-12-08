package dev.marshal.anchor;

/** An attestation of a run's head, held outside the event store. */
public sealed interface Anchor permits GitTagAnchor, TsaAnchor {

    /** What is attested: run, seq and head hash. */
    AnchorStatement statement();

    /** {@code git} or {@code tsa}; used in events and reports. */
    String kind();
}
