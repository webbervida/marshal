package dev.marshal.approvals;

import dev.marshal.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

/**
 * Throwaway signing keys and a matching trust set for {@code make demo} and CI: a {@link
 * Role#DEMO_HUMAN} key and a {@link Role#CI_SCRIPTED_NOT_HUMAN} key, each restricted to the
 * approval namespace. Keys are written only under the given (or a fresh, owner-only temporary)
 * directory; nothing under {@code ~/.ssh} is ever read or written.
 */
public record DemoKeys(Path dir, Path demoKey, Path ciKey, Path allowedSigners, Path roles) {

    public static final String DEMO_PRINCIPAL = "demo@marshal.invalid";
    public static final String CI_PRINCIPAL = "ci@marshal.invalid";

    /** Creates the keys in a new owner-only temporary directory. */
    public static DemoKeys create() {
        try {
            // Owner-only where the file system has POSIX permissions; on Windows the user's temp folder is
            // already private to that user, and asking for POSIX permissions there would throw.
            boolean posix = java.nio.file.FileSystems.getDefault()
                    .supportedFileAttributeViews()
                    .contains("posix");
            return createIn(
                    posix
                            ? Files.createTempDirectory(
                                    "marshal-demo-keys-",
                                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
                            : Files.createTempDirectory("marshal-demo-keys-"));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create a directory for demo keys", e);
        }
    }

    /** Creates the keys in {@code dir}, which must exist and must not already hold them. */
    public static DemoKeys createIn(Path dir) {
        Path demo = dir.resolve("demo_ed25519");
        Path ci = dir.resolve("ci_ed25519");
        SshKeys.generateEd25519(demo, DEMO_PRINCIPAL);
        SshKeys.generateEd25519(ci, CI_PRINCIPAL);
        String signers = SshKeys.allowedSignersLine(DEMO_PRINCIPAL, SshKeys.publicKeyLine(demo)) + "\n"
                + SshKeys.allowedSignersLine(CI_PRINCIPAL, SshKeys.publicKeyLine(ci)) + "\n";
        String roles = Json.canonical(Map.of(
                DEMO_PRINCIPAL, Role.DEMO_HUMAN.name(),
                CI_PRINCIPAL, Role.CI_SCRIPTED_NOT_HUMAN.name()));
        try {
            return new DemoKeys(
                    dir,
                    demo,
                    ci,
                    Files.writeString(dir.resolve("allowed_signers"), signers),
                    Files.writeString(dir.resolve("roles.json"), roles + "\n"));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write demo trust set in " + dir, e);
        }
    }

    public TrustSet trustSet() {
        return TrustSet.load(allowedSigners, roles);
    }
}
