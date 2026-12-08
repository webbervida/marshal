package dev.marshal.anchor;

import java.nio.file.Path;
import java.util.List;

/** Where {@link AnchorVerifier} finds a run's anchors, each paired with its authenticity check. */
@FunctionalInterface
public interface AnchorSource {

    /** Whether an anchor's signature was checked, and how that went. */
    enum Authenticity {
        AUTHENTIC,
        FORGED,
        /** No trust root was configured, so the signature was not checked. */
        UNCHECKED
    }

    record Checked(Anchor anchor, Authenticity authenticity, String detail) {}

    List<Checked> anchors(String runId);

    /**
     * Reads anchors from a git repository and checks their SSH signatures.
     *
     * @param allowedSigners trust root for the tags' SSH signatures; null leaves them {@code UNCHECKED} */
    static AnchorSource git(GitAnchorRepo repo, Path allowedSigners) {
        return runId -> repo.list(runId).stream()
                .map(a -> {
                    if (allowedSigners == null) {
                        return new Checked(a, Authenticity.UNCHECKED, "no allowed signers file given");
                    }
                    String problem = repo.signatureProblem(a, allowedSigners);
                    return problem == null
                            ? new Checked(a, Authenticity.AUTHENTIC, "signature good")
                            : new Checked(a, Authenticity.FORGED, problem);
                })
                .toList();
    }

    /**
     * Reads anchors from a TSA store and checks the replies.
     *
     * @param caFile trust root for the TSA replies; null leaves them {@code UNCHECKED} */
    static AnchorSource tsa(TsaStore store, Path caFile) {
        return runId -> store.list(runId).stream()
                .map(a -> {
                    if (caFile == null) {
                        return new Checked(a, Authenticity.UNCHECKED, "no TSA CA file given");
                    }
                    String problem = TimestampAuthority.verify(a, caFile);
                    return problem == null
                            ? new Checked(a, Authenticity.AUTHENTIC, "timestamp verifies, genTime " + a.genTime())
                            : new Checked(a, Authenticity.FORGED, problem);
                })
                .toList();
    }
}
