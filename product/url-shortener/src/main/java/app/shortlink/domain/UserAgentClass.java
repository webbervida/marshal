package app.shortlink.domain;

import java.util.Locale;

/** Coarse user-agent class stored per click. {@link #value()} is the stored and reported name. */
public enum UserAgentClass {
    BROWSER,
    BOT,
    OTHER;

    /** Lower-case name: {@code browser}, {@code bot} or {@code other}. */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Inverse of {@link #value()}. */
    public static UserAgentClass fromValue(String value) {
        for (UserAgentClass c : values()) {
            if (c.value().equals(value)) {
                return c;
            }
        }
        throw new IllegalArgumentException("unknown user-agent class");
    }
}
