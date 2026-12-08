package dev.marshal.approvals;

/** Why {@link Approvals#submit} refused a signed decision. Recorded in {@code approval.invalid}. */
public enum InvalidReason {
    /** The payload names a different run from the one it was submitted to. */
    RUN_MISMATCH,
    /** No such request in the run. */
    UNKNOWN_REQUEST,
    /** The request is no longer pending: its nonce has been used, or it was voided. */
    REPLAY,
    /** The nonce is not the request's nonce. */
    NONCE_MISMATCH,
    /** The action, digests, policy hash or graph hash differ from what was requested. */
    REQUEST_MISMATCH,
    /** The request expired before the decision arrived. */
    EXPIRED,
    /** The signed time is implausible: before the request or in the future. */
    BAD_TIME,
    /** The principal has no role in the trust set. */
    UNKNOWN_PRINCIPAL,
    /** The signature does not verify for the principal under the trust set. */
    BAD_SIGNATURE,
    /** The artifacts, policy or graph have changed since the request. */
    STALE,
    /** The principal's role does not satisfy the request under the active profile. */
    ROLE_NOT_PERMITTED
}
