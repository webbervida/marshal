package dev.marshal.approvals;

import java.nio.file.Path;
import java.time.Clock;

/**
 * The CI-only approver. It signs with the scripted key whose principal is registered with role
 * {@link Role#CI_SCRIPTED_NOT_HUMAN}; under any profile except {@code ci} its signatures are refused,
 * and even under {@code ci} the outcome is non-releasable. It exists so unattended trial runs can
 * exercise the same signed, digest-bound path a person uses.
 */
public final class ScriptedApprover {

    private final Approvals approvals;
    private final Path ciKey;
    private final Clock clock;
    private final java.util.Map<String, String> rejectFirst;

    public ScriptedApprover(Approvals approvals, Path ciKey, Clock clock) {
        this(approvals, ciKey, clock, java.util.Map.of());
    }

    /**
     * @param rejectFirst node -> reason: the first approval requested at that node (attempt 1) is rejected with
     *     the reason, labelled as scripted; later attempts are approved. Keyed on the attempt, so a restart
     *     decides the same way.
     */
    public ScriptedApprover(Approvals approvals, Path ciKey, Clock clock, java.util.Map<String, String> rejectFirst) {
        this.approvals = approvals;
        this.ciKey = ciKey;
        this.clock = clock;
        this.rejectFirst = java.util.Map.copyOf(rejectFirst);
    }

    public SubmitOutcome approve(ApprovalRequest request, ArtifactState current) {
        return decide(request, current, null, 0);
    }

    /** Approves, unless the script rejects this node's first request. */
    public SubmitOutcome decide(ApprovalRequest request, ArtifactState current, String node, int attempt) {
        boolean reject = node != null && attempt == 1 && rejectFirst.containsKey(node);
        ApprovalPayload payload = ApprovalPayload.forRequest(
                request,
                reject ? Decision.REJECT : Decision.APPROVE,
                reject
                        ? "scripted CI rejection (NOT HUMAN): " + rejectFirst.get(node)
                        : "scripted CI approver (NOT HUMAN)",
                DemoKeys.CI_PRINCIPAL,
                clock.instant());
        SignedApproval signed = new SignedApproval(payload, SshSignatures.sign(payload.canonicalBytes(), ciKey));
        return approvals.submit(request.runId(), signed, current);
    }
}
