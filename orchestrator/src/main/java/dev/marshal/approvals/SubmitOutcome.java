package dev.marshal.approvals;

/** What {@link Approvals#submit} recorded. Exactly one event was appended for each outcome. */
public sealed interface SubmitOutcome {

    String requestId();

    /** {@code approval.granted}. {@code releasable} is false for demo and CI signers. */
    record Granted(String requestId, String principal, Role role, boolean releasable) implements SubmitOutcome {}

    /** {@code approval.rejected}. */
    record Rejected(String requestId, String principal, Role role, String reason) implements SubmitOutcome {}

    /** {@code approval.invalid}: nothing was decided. */
    record Invalid(String requestId, InvalidReason reason, String detail) implements SubmitOutcome {}
}
