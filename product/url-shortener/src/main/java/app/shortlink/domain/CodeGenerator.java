package app.shortlink.domain;

import java.security.SecureRandom;
import java.util.Objects;
import java.util.random.RandomGenerator;

/** Generates short codes: 7 characters of [A-Za-z0-9] from {@link SecureRandom} (REQ-003). */
public final class CodeGenerator {

    public static final int LENGTH = 7;
    static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private final RandomGenerator random;

    public CodeGenerator() {
        this(new SecureRandom());
    }

    CodeGenerator(RandomGenerator random) {
        this.random = Objects.requireNonNull(random, "random");
    }

    public String next() {
        char[] code = new char[LENGTH];
        for (int i = 0; i < LENGTH; i++) {
            code[i] = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
        }
        return new String(code);
    }
}
