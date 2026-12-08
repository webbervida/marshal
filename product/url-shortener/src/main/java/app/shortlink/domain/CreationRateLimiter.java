package app.shortlink.domain;

/**
 * Port: per-owner allowance for POST /api/v1/links (REQ-038), shared by all instances (REQ-039). Every call uses one
 * unit of the owner's allowance.
 */
public interface CreationRateLimiter {

    /**
     * Uses one creation of the owner's allowance.
     *
     * @throws RateLimitedException when the allowance for the current window is used up
     */
    void consume(OwnerId owner);
}
