package app.shortlink.domain;

import java.util.Objects;

/** A stored Idempotency-Key: the request hash it was first used with and the link that request created. */
public record IdempotentCreate(String requestHash, Link link) {
    public IdempotentCreate {
        Objects.requireNonNull(requestHash, "requestHash");
        Objects.requireNonNull(link, "link");
    }
}
