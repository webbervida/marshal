package dev.marshal.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** SHA-256 helpers. All content addresses and chain links in Marshal are lowercase hex SHA-256. */
public final class Hashing {
    private Hashing() {}

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256(String s) {
        return sha256(s.getBytes(StandardCharsets.UTF_8));
    }

    /** Hash of the canonical JSON form of a value. */
    public static String canonical(Object value) {
        return sha256(Json.canonicalBytes(value));
    }
}
