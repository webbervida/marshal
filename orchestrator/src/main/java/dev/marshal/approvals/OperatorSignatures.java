package dev.marshal.approvals;

import dev.marshal.util.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Signed operator commands (stop, resume, resolve an escalation). An operator command changes a run's
 * course, so, like an approval, it is attributed only to the principal whose registered key signed it:
 * the actor in the log is derived from that principal's role, never from the operating-system user. A
 * scripted CI key therefore records as {@code ci:...}, and only a key registered with a person's role
 * records as {@code human:...}.
 *
 * <p>The signature uses its own namespace, so an approval signature can never be replayed as an operator
 * command or the other way round.
 */
public final class OperatorSignatures {
    /** Signature namespace for operator commands. */
    public static final String NAMESPACE = "marshal-operator";

    private OperatorSignatures() {}

    /**
     * A signed operator statement.
     *
     * @param principal the registered principal that signed
     * @param role its role in the trust set
     * @param actor the event-log actor, e.g. {@code human:will@example.com} or {@code ci:ci@marshal.invalid}
     * @param statement the canonical JSON that was signed
     * @param signature the armored ssh signature
     * @param trustSetHash the trust set the signature was checked against
     */
    public record Signed(
            String principal, Role role, String actor, String statement, String signature, String trustSetHash) {

        /** The payload of the {@code operator.command} event. */
        public Map<String, Object> eventPayload() {
            return Map.of(
                    "principal", principal,
                    "role", role.name(),
                    "statement", statement,
                    "signature", signature,
                    "trust_set_hash", trustSetHash);
        }
    }

    /**
     * Signs {@code statement} with {@code key} and checks the result against {@code trust} before returning,
     * so an unregistered key, a key without a role or a failed signature never reaches the log.
     *
     * @param principalOrNull the principal to sign as; null means the only principal the key is registered for
     */
    public static Signed sign(TrustSet trust, Path key, String principalOrNull, Map<String, Object> statement) {
        String principal = principalOrNull != null ? principalOrNull : solePrincipal(trust, key);
        Role role = trust.roleOf(principal)
                .orElseThrow(() -> new IllegalArgumentException(principal + " has no role in the trust set"));
        String canonical = Json.canonical(new TreeMap<>(statement));
        String signature = SshSignatures.sign(canonical.getBytes(StandardCharsets.UTF_8), key, NAMESPACE);
        SshSignatures.Check check = SshSignatures.verify(
                trust.allowedSigners(), principal, canonical.getBytes(StandardCharsets.UTF_8), signature, NAMESPACE);
        if (!check.valid()) {
            throw new IllegalArgumentException("signature by " + principal + " does not verify as an operator "
                    + "command (is \"" + NAMESPACE + "\" in the key's allowed namespaces?): " + check.detail());
        }
        return new Signed(principal, role, role.actor(principal), canonical, signature, trust.hash());
    }

    /** Whether {@code signature} is {@code principal}'s operator signature over {@code statement}. */
    public static boolean verify(TrustSet trust, String principal, String statement, String signature) {
        return SshSignatures.verify(
                        trust.allowedSigners(),
                        principal,
                        statement.getBytes(StandardCharsets.UTF_8),
                        signature,
                        NAMESPACE)
                .valid();
    }

    private static String solePrincipal(TrustSet trust, Path key) {
        List<String> candidates = trust.principalsForKey(SshKeys.keyBlob(SshKeys.publicKeyLine(key)));
        if (candidates.size() != 1) {
            throw new IllegalArgumentException("key " + key + " is registered for "
                    + (candidates.isEmpty() ? "no principal with a role" : candidates) + "; pass --principal");
        }
        return candidates.getFirst();
    }
}
