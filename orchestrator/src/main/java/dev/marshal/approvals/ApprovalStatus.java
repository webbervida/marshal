package dev.marshal.approvals;

/** The state of a request, as projected from the event log by {@link ApprovalLedger}. */
public enum ApprovalStatus {
    /** Requested, undecided and not yet expired. */
    PENDING,
    /** Approved by an admissible principal over artifacts that have not changed since. */
    GRANTED,
    /** Rejected by an admissible principal. Final. */
    REJECTED,
    /** Granted or pending, then the bound artifacts, policy or graph changed. Final. */
    VOIDED,
    /** Undecided when its expiry passed. Final. */
    EXPIRED
}
