package dev.marshal.approvals;

import dev.marshal.approvals.SubmitOutcome.Granted;
import dev.marshal.approvals.SubmitOutcome.Invalid;
import dev.marshal.approvals.SubmitOutcome.Rejected;
import dev.marshal.host.DatabaseEnv;
import dev.marshal.store.JdbcEventLog;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * Shared body of {@code marshal approve} and {@code marshal reject}: load the pending request from
 * the log, build the payload, sign it with the operator's key, and submit it. The current artifact
 * state is recomputed from {@code --workspace} (digest names are workspace-relative paths) and the
 * given policy and graph hashes, so a signature over stale artifacts is recorded as invalid.
 *
 * <p>Exit codes: 0 the decision was recorded; 1 it was refused (recorded as {@code
 * approval.invalid}) or there is no pending request; 2 usage error.
 */
abstract class DecisionCommand implements Callable<Integer> {

    @Spec
    CommandSpec spec;

    @Option(names = "--run", required = true, description = "run id")
    String runId;

    @Option(names = "--request", required = true, description = "approval request id")
    String requestId;

    @Option(
            names = "--key",
            required = true,
            description = "signing key: a private key, or a .pub whose private half is in ssh-agent")
    Path key;

    @Option(names = "--principal", description = "principal to sign as (default: the one the key is registered for)")
    String principal;

    @Option(
            names = "--allowed-signers",
            defaultValue = "${env:MARSHAL_ALLOWED_SIGNERS}",
            description = "allowed_signers file (default: env MARSHAL_ALLOWED_SIGNERS)")
    Path allowedSigners;

    @Option(
            names = "--roles",
            defaultValue = "${env:MARSHAL_ROLES}",
            description = "roles JSON file (default: env MARSHAL_ROLES)")
    Path roles;

    @Option(
            names = "--profile",
            description = "normal | demo | ci; must match the run's recorded profile (default: the run's)")
    String profile;

    @Option(
            names = "--workspace",
            required = true,
            description = "directory the request's artifact names are relative to")
    Path workspace;

    @Option(names = "--policy-hash", required = true, description = "SHA-256 of the currently active policy")
    String policyHash;

    @Option(names = "--graph-hash", required = true, description = "SHA-256 of the current graph")
    String graphHash;

    abstract Decision decision();

    abstract String reason();

    @Override
    public Integer call() {
        if (allowedSigners == null || roles == null) {
            throw new ParameterException(spec.commandLine(), "--allowed-signers and --roles are required");
        }
        PrintWriter out = spec.commandLine().getOut();
        TrustSet trust = TrustSet.load(allowedSigners, roles);
        JdbcEventLog log = new JdbcEventLog(DatabaseEnv.fromEnvironment());
        // The run decides the trust set and profile, never the caller: a decision judged against files or a profile
        // the caller chose could make anyone a human approver.
        Profile runProfile = RunTrust.recordedProfile(log, runId)
                .orElse(profile == null ? Profile.NORMAL : Profile.fromWire(profile));
        if (profile != null && Profile.fromWire(profile) != runProfile) {
            throw new ParameterException(
                    spec.commandLine(),
                    "--profile " + profile + " differs from the run's profile " + runProfile.wire());
        }
        try {
            RunTrust.requireSame(log, runId, trust, runProfile, false);
        } catch (IllegalStateException e) {
            throw new ParameterException(spec.commandLine(), e.getMessage());
        }
        Approvals approvals = new Approvals(log, trust, runProfile, Clock.systemUTC());
        Optional<ApprovalRequest> pending = approvals.pending(runId, requestId);
        if (pending.isEmpty()) {
            out.printf(
                    "request %s in run %s is %s, not pending%n",
                    requestId,
                    runId,
                    approvals.status(runId, requestId).map(Enum::name).orElse("unknown"));
            return 1;
        }
        ApprovalRequest request = pending.get();
        String signer = principal != null ? principal : soleRegisteredPrincipal(trust);
        ApprovalPayload payload = ApprovalPayload.forRequest(
                request, decision(), reason(), signer, Clock.systemUTC().instant());
        out.printf("%s %s for run %s as %s%n", decision().wire(), request.action(), runId, signer);
        request.digests().forEach((name, sha) -> out.printf("  %s  %s%n", sha, name));
        SignedApproval signed = new SignedApproval(payload, SshSignatures.sign(payload.canonicalBytes(), key));
        ArtifactState current =
                ArtifactState.fromWorkspace(workspace, request.digests().keySet(), policyHash, graphHash);
        return switch (approvals.submit(runId, signed, current)) {
            case Granted g -> {
                out.printf("GRANTED %s (role %s, releasable=%s)%n", g.requestId(), g.role(), g.releasable());
                yield 0;
            }
            case Rejected r -> {
                out.printf("REJECTED %s: %s%n", r.requestId(), r.reason());
                yield 0;
            }
            case Invalid i -> {
                out.printf("INVALID %s: %s: %s%n", i.requestId(), i.reason(), i.detail());
                yield 1;
            }
        };
    }

    private String soleRegisteredPrincipal(TrustSet trust) {
        List<String> candidates = trust.principalsForKey(SshKeys.keyBlob(SshKeys.publicKeyLine(key)));
        if (candidates.size() != 1) {
            throw new ParameterException(
                    spec.commandLine(),
                    "key " + key + " is registered for "
                            + (candidates.isEmpty() ? "no principal with a role" : candidates) + "; pass --principal");
        }
        return candidates.getFirst();
    }
}
