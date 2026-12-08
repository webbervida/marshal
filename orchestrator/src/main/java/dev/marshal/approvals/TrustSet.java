package dev.marshal.approvals;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Who may sign, and as what: an OpenSSH allowed_signers file plus a roles file, a JSON object
 * mapping each principal to a {@link Role} name. A principal is in the trust set only if it has a
 * role; the allowed_signers file decides which keys may sign for it.
 *
 * <p>Both files are read once, at {@link #load}; the in-memory bytes are what verification uses,
 * and {@link #hash()} (recorded in every decision event) commits to exactly those bytes.
 */
public final class TrustSet {
    private final byte[] allowedSigners;
    private final NavigableMap<String, Role> roles;
    private final String hash;

    private TrustSet(byte[] allowedSigners, byte[] rolesFile) {
        this.allowedSigners = allowedSigners.clone();
        this.roles = Collections.unmodifiableNavigableMap(parseRoles(rolesFile));
        checkAllowedSigners(new String(allowedSigners, StandardCharsets.UTF_8));
        this.hash = Hashing.canonical(Map.of(
                "allowed_signers_sha256", Hashing.sha256(allowedSigners),
                "roles_sha256", Hashing.sha256(rolesFile)));
    }

    public static TrustSet load(Path allowedSignersFile, Path rolesFile) {
        try {
            return new TrustSet(Files.readAllBytes(allowedSignersFile), Files.readAllBytes(rolesFile));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read trust set: " + e.getMessage(), e);
        }
    }

    /** SHA-256 of the canonical JSON {@code {allowed_signers_sha256, roles_sha256}}. */
    public String hash() {
        return hash;
    }

    public Optional<Role> roleOf(String principal) {
        return Optional.ofNullable(roles.get(principal));
    }

    public SortedMap<String, Role> roles() {
        return roles;
    }

    byte[] allowedSigners() {
        return allowedSigners.clone();
    }

    /**
     * Principals with a role whose allowed_signers lines list the public key {@code keyBlob} (the
     * base64 field of an OpenSSH public key).
     */
    List<String> principalsForKey(String keyBlob) {
        String text = new String(allowedSigners, StandardCharsets.UTF_8);
        return text.lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .map(line -> line.split("\\s+"))
                .filter(tokens -> List.of(tokens).contains(keyBlob))
                .flatMap(tokens -> List.of(tokens[0].split(",")).stream())
                .filter(roles::containsKey)
                .distinct()
                .toList();
    }

    /**
     * Every allowed_signers line names exactly the principals it may sign for: no patterns ({@code * ? !}), no
     * {@code cert-authority} lines (a CA could mint keys for any principal). A principal listed without a role
     * is allowed but can never sign (it is not in the trust set). Otherwise one key could sign as a principal it was never registered for.
     */
    private static void checkAllowedSigners(String text) {
        for (String raw : text.lines().toList()) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.toLowerCase(java.util.Locale.ROOT).contains("cert-authority")) {
                throw new IllegalArgumentException("allowed_signers: cert-authority lines are not accepted: " + line);
            }
            for (String principal : line.split("\\s+")[0].split(",")) {
                if (principal.matches(".*[*?!].*")) {
                    throw new IllegalArgumentException(
                            "allowed_signers: principal patterns are not accepted: " + principal);
                }
            }
        }
    }

    private static NavigableMap<String, Role> parseRoles(byte[] rolesFile) {
        JsonNode root;
        try {
            root = Json.MAPPER.readTree(rolesFile);
        } catch (IOException e) {
            throw new IllegalArgumentException("roles file is not valid JSON: " + e.getMessage(), e);
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("roles file must be a JSON object of principal -> role");
        }
        NavigableMap<String, Role> roles = new TreeMap<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = root.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            if (!e.getValue().isTextual()) {
                throw new IllegalArgumentException("role of " + e.getKey() + " must be a string");
            }
            roles.put(Require.principal(e.getKey()), Role.valueOf(e.getValue().textValue()));
        }
        return roles;
    }
}
