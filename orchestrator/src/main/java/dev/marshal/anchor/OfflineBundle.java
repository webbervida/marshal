package dev.marshal.anchor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Exports what a reviewer needs to check a run's anchors with stock {@code git} and {@code
 * openssl}, offline: a {@code git bundle} of the anchor tags plus the allowed_signers file, the
 * TSA {@code .tsq/.tsr/.statement.json} files plus the TSA CA chain, and {@code VERIFY.txt} with
 * the exact commands. The reviewer compares each statement's {@code head_hash} with their copy of
 * the log.
 */
public final class OfflineBundle {
    private OfflineBundle() {}

    /**
     * Writes an offline verification bundle.
     *
     * @param gitSigners allowed_signers for the anchor tags, or null to omit the git part
     * @param tsaCa the TSA CA chain, or null to omit the TSA part
     * @param out a directory that must not exist yet
     */
    public static void export(String runId, GitAnchorRepo git, Path gitSigners, TsaStore tsa, Path tsaCa, Path out) {
        AnchorStatement.requireAnchorableRunId(runId);
        StringBuilder howTo = new StringBuilder("Offline verification of the anchors of run " + runId + ".\n");
        try {
            Files.createDirectories(out.getParent() == null ? Path.of(".") : out.getParent());
            Files.createDirectory(out);
            if (gitSigners != null && !git.list(runId).isEmpty()) {
                git.bundle(runId, out.resolve("anchors.bundle"));
                Files.copy(gitSigners, out.resolve("git_allowed_signers"));
                howTo.append("""

                        Git tags (SSH-signed; the message is the anchored statement). Run from this folder; on a
                        read-only checkout, copy the folder somewhere writable first:
                          git init -q --bare check.git
                          git -C check.git fetch -q ../anchors.bundle 'refs/tags/*:refs/tags/*'
                          git -C check.git tag -l
                        then, for each tag it lists:
                        """);
                for (var a : git.list(runId)) {
                    howTo.append("  git -C check.git -c gpg.ssh.allowedSignersFile=../git_allowed_signers tag -v ")
                            .append(a.tagName())
                            .append('\n');
                }
            }
            if (tsaCa != null && !tsa.list(runId).isEmpty()) {
                tsa.copyRun(runId, out.resolve("tsa"));
                Files.copy(tsaCa, out.resolve("tsa").resolve("tsa-ca.pem"));
                howTo.append("""

                        RFC 3161 timestamps (for each <seq>):
                          cd tsa
                          openssl ts -verify -in <seq>.tsr -queryfile <seq>.tsq -CAfile tsa-ca.pem
                          openssl ts -verify -in <seq>.tsr -data <seq>.statement.json -CAfile tsa-ca.pem
                          openssl ts -reply -in <seq>.tsr -text    # shows the TSA's genTime
                        """);
            }
            Files.writeString(out.resolve("VERIFY.txt"), howTo);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot export offline bundle to " + out, e);
        }
    }
}
