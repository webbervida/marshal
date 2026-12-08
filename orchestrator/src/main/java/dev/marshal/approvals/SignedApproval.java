package dev.marshal.approvals;

import java.util.Objects;

/**
 * A payload plus its armored SSH signature ({@code -----BEGIN SSH SIGNATURE-----}) over {@link
 * ApprovalPayload#canonicalBytes()} in namespace {@value SshSignatures#NAMESPACE}. Nothing about
 * it is trusted until {@link Approvals#submit} has verified it.
 */
public record SignedApproval(ApprovalPayload payload, String signature) {
    public SignedApproval {
        Objects.requireNonNull(payload, "payload");
        Require.nonBlank(signature, "signature");
    }
}
