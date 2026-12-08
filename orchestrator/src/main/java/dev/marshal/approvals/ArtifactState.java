package dev.marshal.approvals;

import dev.marshal.util.Hashing;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The current state of what approvals bind to: artifact digests (name to SHA-256 hex), the active
 * policy hash and the graph hash. Supplied by the caller at the moment of judging, never taken from
 * the request, so that any change since the request voids the approval.
 */
public record ArtifactState(SortedMap<String, String> digests, String policyHash, String graphHash) {

    public ArtifactState {
        digests = Collections.unmodifiableSortedMap(new TreeMap<>(digests));
        digests.forEach((artifact, sha) -> Require.sha256Hex(sha, "digest of " + artifact));
        Require.sha256Hex(policyHash, "policyHash");
        Require.sha256Hex(graphHash, "graphHash");
    }

    public static ArtifactState of(Map<String, String> digests, String policyHash, String graphHash) {
        return new ArtifactState(new TreeMap<>(digests), policyHash, graphHash);
    }

    /**
     * Hashes the named artifacts as files under {@code workspace}. Names are workspace-relative
     * paths; a name that escapes the workspace is refused, and a missing file is simply absent (and
     * therefore stale against any approval that names it).
     */
    public static ArtifactState fromWorkspace(
            Path workspace, Collection<String> names, String policyHash, String graphHash) {
        Path root = workspace.toAbsolutePath().normalize();
        SortedMap<String, String> digests = new TreeMap<>();
        for (String name : names) {
            Path file = root.resolve(name).normalize();
            if (!file.startsWith(root) || file.equals(root)) {
                throw new IllegalArgumentException("artifact name escapes the workspace: " + name);
            }
            if (Files.isRegularFile(file)) {
                try {
                    digests.put(name, Hashing.sha256(Files.readAllBytes(file)));
                } catch (IOException e) {
                    throw new UncheckedIOException("cannot hash artifact " + file, e);
                }
            }
        }
        return new ArtifactState(digests, policyHash, graphHash);
    }

    /**
     * What differs between this state and what {@code request} bound to, as {@code digest:<name>},
     * {@code policy_hash} and {@code graph_hash}; empty iff the request is still current. Artifacts
     * the request does not name are out of its scope and ignored.
     */
    public List<String> staleAgainst(ApprovalRequest request) {
        List<String> changed = new ArrayList<>();
        request.digests().forEach((artifact, sha) -> {
            if (!sha.equals(digests.get(artifact))) {
                changed.add("digest:" + artifact);
            }
        });
        if (!request.policyHash().equals(policyHash)) {
            changed.add("policy_hash");
        }
        if (!request.graphHash().equals(graphHash)) {
            changed.add("graph_hash");
        }
        return changed;
    }
}
