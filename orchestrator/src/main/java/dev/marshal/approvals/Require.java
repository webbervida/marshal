package dev.marshal.approvals;

import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** Argument checks for this package. Every check throws rather than coerce. */
final class Require {
    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");
    /** Principals are passed to ssh-keygen and written into allowed_signers: no spaces, commas, wildcards. */
    private static final Pattern PRINCIPAL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._@+-]*");

    private Require() {}

    static String sha256Hex(String value, String name) {
        Objects.requireNonNull(value, name);
        if (!SHA256_HEX.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must be 64 lowercase hex characters: " + value);
        }
        return value;
    }

    static String nonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    static String principal(String value) {
        Objects.requireNonNull(value, "principal");
        if (!PRINCIPAL.matcher(value).matches()) {
            throw new IllegalArgumentException("invalid principal: " + value);
        }
        return value;
    }

    static void digests(Map<String, String> digests) {
        Objects.requireNonNull(digests, "digests");
        if (digests.isEmpty()) {
            throw new IllegalArgumentException("digests must name at least one artifact");
        }
        digests.forEach((artifact, sha) -> {
            nonBlank(artifact, "artifact name");
            sha256Hex(sha, "digest of " + artifact);
        });
    }
}
