package app.shortlink.domain;

import java.util.List;
import java.util.Optional;

/** Port: link persistence. */
public interface LinkStore {

    /** Result of {@link #insert}. */
    enum InsertOutcome {
        /** The link (and the idempotency claim, if any) was stored. */
        INSERTED,
        /** A link with this code exists; nothing was stored. */
        CODE_TAKEN,
        /** Another request stored the same owner + Idempotency-Key first; nothing was stored. */
        IDEMPOTENCY_KEY_TAKEN
    }

    /**
     * Inserts the link and, if {@code claim} is not null, the idempotency row pointing at it, in one transaction:
     * either both are stored or neither.
     */
    InsertOutcome insert(Link link, IdempotencyClaim claim);

    /** The stored use of an owner's Idempotency-Key, with the link it created. */
    Optional<IdempotentCreate> findIdempotent(OwnerId owner, String idempotencyKey);

    Optional<Link> findByCode(String code);

    /** The owner's links, oldest first. */
    List<Link> findByOwner(OwnerId owner);

    /** Marks the link disabled. Idempotent. */
    void disable(String code);
}
