package app.shortlink.domain;

import java.util.Objects;

/**
 * Visitor hash = lower-case hex SHA-256 of UTF-8(ip + saltHex), with the shared salt of the click's UTC day
 * (ADR 0004). Runs in the request thread so only the hash ever leaves it.
 */
public final class VisitorHasher {

    private VisitorHasher() {}

    public static String hash(String ip, String saltHex) {
        Objects.requireNonNull(ip, "ip");
        Objects.requireNonNull(saltHex, "saltHex");
        return Sha256.hex(ip + saltHex);
    }
}
