package dev.marshal.approvals;

import java.nio.file.Path;
import java.time.Clock;

/**
 * Signs a decision on a pending request with an ssh key a person controls (their own, or the
 * temporary demo key). The signature covers the request's digests, policy and graph hashes, nonce,
 * decision and reason; {@link Approvals#submit} then validates it fail-closed.
 */
public final class KeySigner {

    private final Path key;
    private final String principal;
    private final Clock clock;

    public KeySigner(Path key, String principal, Clock clock) {
        this.key = key;
        this.principal = principal;
        this.clock = clock;
    }

    public SignedApproval sign(ApprovalRequest request, Decision decision, String reason) {
        ApprovalPayload payload = ApprovalPayload.forRequest(request, decision, reason, principal, clock.instant());
        return new SignedApproval(payload, SshSignatures.sign(payload.canonicalBytes(), key));
    }
}
