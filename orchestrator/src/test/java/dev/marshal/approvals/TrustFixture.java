package dev.marshal.approvals;

import dev.marshal.testing.HostTools;
import dev.marshal.util.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Real ed25519 keys and a trust set: one principal per role, plus {@code mallory}, whose key is in
 * allowed_signers but who has no role.
 */
record TrustFixture(Path dir, Map<String, Path> keys, TrustSet trust) {
    static final String HUMAN = "alice@example.test";
    static final String PLATFORM = "pat@example.test";
    static final String DEMO = DemoKeys.DEMO_PRINCIPAL;
    static final String CI = DemoKeys.CI_PRINCIPAL;
    static final String MALLORY = "mallory@example.test";

    static TrustFixture create(Path dir) throws IOException {
        HostTools.assumeInstalled("ssh-keygen");
        DemoKeys demo = DemoKeys.createIn(dir);
        Map<String, Path> keys = new LinkedHashMap<>();
        keys.put(DEMO, demo.demoKey());
        keys.put(CI, demo.ciKey());
        StringBuilder signers = new StringBuilder(Files.readString(demo.allowedSigners()));
        for (String p : new String[] {HUMAN, PLATFORM, MALLORY}) {
            Path key = dir.resolve(p.substring(0, p.indexOf('@')) + "_ed25519");
            SshKeys.generateEd25519(key, p);
            keys.put(p, key);
            signers.append(SshKeys.allowedSignersLine(p, SshKeys.publicKeyLine(key)))
                    .append('\n');
        }
        Path allowed = Files.writeString(dir.resolve("all_allowed_signers"), signers);
        Path roles = Files.writeString(
                dir.resolve("all_roles.json"),
                Json.canonical(Map.of(
                        HUMAN,
                        "HUMAN",
                        PLATFORM,
                        "PLATFORM_APPROVER",
                        DEMO,
                        "DEMO_HUMAN",
                        CI,
                        "CI_SCRIPTED_NOT_HUMAN")));
        return new TrustFixture(dir, Map.copyOf(keys), TrustSet.load(allowed, roles));
    }

    Path key(String principal) {
        return keys.get(principal);
    }

    SignedApproval sign(ApprovalPayload payload, String keyOf) {
        return new SignedApproval(payload, SshSignatures.sign(payload.canonicalBytes(), key(keyOf)));
    }
}
