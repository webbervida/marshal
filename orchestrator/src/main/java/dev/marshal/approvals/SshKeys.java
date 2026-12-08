package dev.marshal.approvals;

import dev.marshal.host.Proc;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Key-file plumbing around {@code ssh-keygen}: generation and public-key lookup. */
final class SshKeys {
    private SshKeys() {}

    /** Generates an unencrypted ed25519 keypair at {@code privateKey} and {@code privateKey.pub}. */
    static void generateEd25519(Path privateKey, String comment) {
        Proc.of("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", comment, "-f", privateKey.toString())
                .runChecked();
    }

    /**
     * The OpenSSH public key line for {@code key}: the file itself if it is a {@code .pub}, else
     * the sibling {@code .pub} file, else derived with {@code ssh-keygen -y}.
     */
    static String publicKeyLine(Path key) {
        try {
            if (key.getFileName().toString().endsWith(".pub")) {
                return Files.readString(key).strip();
            }
            Path sibling = key.resolveSibling(key.getFileName() + ".pub");
            if (Files.isRegularFile(sibling)) {
                return Files.readString(sibling).strip();
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read public key for " + key, e);
        }
        return Proc.of("ssh-keygen", "-y", "-f", key.toString())
                .runChecked()
                .stdoutText()
                .strip();
    }

    /** The base64 key blob (second field) of an OpenSSH public key line. */
    static String keyBlob(String publicKeyLine) {
        String[] fields = publicKeyLine.strip().split("\\s+", 0);
        if (fields.length < 2) {
            throw new IllegalArgumentException("not an OpenSSH public key: " + publicKeyLine);
        }
        return fields[1];
    }

    /** An allowed_signers line restricting {@code principal}'s key to approval and operator signatures. */
    static String allowedSignersLine(String principal, String publicKeyLine) {
        return Require.principal(principal) + " namespaces=\"" + SshSignatures.NAMESPACE + ","
                + OperatorSignatures.NAMESPACE + "\" "
                + publicKeyLine.strip();
    }
}
