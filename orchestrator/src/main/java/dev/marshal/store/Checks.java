package dev.marshal.store;

import java.util.Objects;
import java.util.regex.Pattern;

/** Argument checks shared by the store's records. Every check throws rather than coerce. */
final class Checks {
    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

    private Checks() {}

    static String sha256Hex(String value, String name) {
        Objects.requireNonNull(value, name);
        if (!SHA256_HEX.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must be 64 lowercase hex characters: " + value);
        }
        return value;
    }

    static String optionalSha256Hex(String value, String name) {
        return value == null ? null : sha256Hex(value, name);
    }

    static String nonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    static String optionalNonBlank(String value, String name) {
        return value == null ? null : nonBlank(value, name);
    }
}
