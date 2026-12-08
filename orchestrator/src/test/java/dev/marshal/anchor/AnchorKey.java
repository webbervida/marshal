package dev.marshal.anchor;

import dev.marshal.host.Proc;
import dev.marshal.testing.HostTools;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** A throwaway ed25519 anchor-signing key and an allowed_signers file trusting it for git. */
record AnchorKey(Path key, Path allowedSigners) {

    static AnchorKey create(Path dir, String name) throws IOException {
        HostTools.assumeInstalled("ssh-keygen", "git");
        Path key = dir.resolve(name);
        Proc.of("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", name, "-f", key.toString())
                .runChecked();
        String pub = Files.readString(dir.resolve(name + ".pub")).strip();
        Path signers = Files.writeString(
                dir.resolve(name + ".allowed_signers"), name + "@marshal.invalid namespaces=\"git\" " + pub + "\n");
        return new AnchorKey(key, signers);
    }
}
