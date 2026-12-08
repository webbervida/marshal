package app.shortlink.domain;

import java.util.Objects;

/**
 * An owner's Idempotency-Key together with the hash of the normalized request it was used for.
 *
 * @param requestHash hex SHA-256 of {@code normalizedUrl|alias|expiresAt}
 */
public record IdempotencyClaim(OwnerId owner, String key, String requestHash) {
    public IdempotencyClaim {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(requestHash, "requestHash");
    }
}
