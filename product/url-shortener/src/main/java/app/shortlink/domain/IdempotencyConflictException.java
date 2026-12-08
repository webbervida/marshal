package app.shortlink.domain;

/** The Idempotency-Key was already used by this owner with a different request body. Mapped to 409. */
public class IdempotencyConflictException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public IdempotencyConflictException() {
        super("The Idempotency-Key was already used with a different request body");
    }
}
