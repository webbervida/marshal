package dev.marshal.approvals;

/** Public names of the approval ledger's event types, for components that react to decisions. */
public final class ApprovalEvents {
    public static final String REQUESTED = ApprovalLedger.REQUESTED;
    public static final String GRANTED = ApprovalLedger.GRANTED;
    public static final String REJECTED = ApprovalLedger.REJECTED;
    public static final String INVALID = ApprovalLedger.INVALID;
    public static final String VOIDED = ApprovalLedger.VOIDED;

    private ApprovalEvents() {}
}
