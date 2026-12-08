package app.shortlink.domain;

import java.util.Objects;

/** Identifies a link owner: the owner name from an API key's bootstrap pair. */
public record OwnerId(String value) {
    public OwnerId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("owner must not be blank");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
