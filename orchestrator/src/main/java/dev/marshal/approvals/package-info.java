/**
 * Signed, digest-bound, durable human approvals for high-impact actions.
 *
 * <p>Lifecycle, entirely recorded in the run's {@link dev.marshal.store.EventLog}:
 *
 * <ol>
 *   <li>{@link dev.marshal.approvals.Approvals#request} appends {@code approval.requested}, binding
 *       an {@link dev.marshal.approvals.HighImpactAction} to artifact digests, the policy hash, the
 *       graph hash, a fresh 32-byte nonce, an expiry and a required role.
 *   <li>A principal signs the canonical {@link dev.marshal.approvals.ApprovalPayload} with {@code
 *       ssh-keygen -Y sign -n marshal-approval}.
 *   <li>{@link dev.marshal.approvals.Approvals#submit} validates fail-closed and appends exactly one
 *       of {@code approval.granted}, {@code approval.rejected} or {@code approval.invalid}.
 *   <li>{@link dev.marshal.approvals.Approvals#voidIfStale} appends {@code approval.voided} when
 *       the approved artifacts, policy or graph change.
 * </ol>
 *
 * <p>Status is never stored separately: {@link dev.marshal.approvals.ApprovalLedger} derives it
 * from the log, so it survives restarts and cannot drift from the evidence.
 */
package dev.marshal.approvals;
