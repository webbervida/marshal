package dev.marshal.approvals;

import dev.marshal.host.Proc;
import dev.marshal.host.ProcResult;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * SSH signatures over approval payloads, via {@code ssh-keygen -Y}. Signing works with a private
 * key file, with a public key file whose private half is held by {@code ssh-agent} (the agent is
 * reached through the inherited {@code SSH_AUTH_SOCK}), and with FIDO {@code sk-} keys; the latter
 * may wait for a touch, hence the generous timeout.
 */
final class SshSignatures {
    /** Signature namespace: a signature made for any other purpose never verifies as an approval. */
    static final String NAMESPACE = "marshal-approval";

    private static final Duration SIGN_TIMEOUT = Duration.ofMinutes(2);

    private SshSignatures() {}

    /** Signs {@code message}; returns the armored signature. */
    static String sign(byte[] message, Path key) {
        return sign(message, key, NAMESPACE);
    }

    /** Signs {@code message} in {@code namespace}; returns the armored signature. */
    static String sign(byte[] message, Path key, String namespace) {
        ProcResult r = Proc.of("ssh-keygen", "-Y", "sign", "-f", key.toString(), "-n", namespace)
                .withStdin(message)
                .withTimeout(SIGN_TIMEOUT)
                .runChecked();
        return r.stdoutText();
    }

    /** The outcome of one verification; {@code detail} is ssh-keygen's own explanation. */
    record Check(boolean valid, String detail) {}

    /**
     * Verifies that {@code signature} is {@code principal}'s signature over {@code message} in
     * {@link #NAMESPACE}, against exactly the given allowed_signers content (written to a private
     * temporary file, so the bytes that were hashed into the trust set are the bytes that judge).
     */
    static Check verify(byte[] allowedSigners, String principal, byte[] message, String signature) {
        return verify(allowedSigners, principal, message, signature, NAMESPACE);
    }

    /** As {@link #verify(byte[], String, byte[], String)}, in {@code namespace}. */
    static Check verify(byte[] allowedSigners, String principal, byte[] message, String signature, String namespace) {
        Path dir = null;
        try {
            dir = Files.createTempDirectory("marshal-verify-");
            Path signers = Files.write(dir.resolve("allowed_signers"), allowedSigners);
            Path sig = Files.writeString(dir.resolve("payload.sig"), signature, StandardCharsets.US_ASCII);
            ProcResult r = Proc.of(
                            "ssh-keygen",
                            "-Y",
                            "verify",
                            "-f",
                            signers.toString(),
                            "-I",
                            principal,
                            "-n",
                            namespace,
                            "-s",
                            sig.toString())
                    .withStdin(message)
                    .run();
            String detail = (r.stdoutText() + r.stderr()).strip();
            return new Check(r.succeeded(), detail);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot stage signature verification", e);
        } finally {
            deleteTree(dir);
        }
    }

    private static void deleteTree(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot remove temporary directory " + dir, e);
        }
    }
}
