package app.shortlink.domain;

/** The owner used up their creation allowance for the current window. Mapped to 429 with Retry-After. */
public class RateLimitedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final long retryAfterSeconds;

    /** @param retryAfterSeconds whole seconds until the window resets; values below 1 are raised to 1 */
    public RateLimitedException(long retryAfterSeconds) {
        super("Too many link creations; retry later");
        this.retryAfterSeconds = Math.max(1L, retryAfterSeconds);
    }

    /** Whole seconds (at least 1) until a creation is allowed again. */
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    /** ceil(nanos / 1e9), at least 1: the Retry-After value for a wait of the given nanoseconds. */
    public static long secondsToWait(long nanos) {
        if (nanos <= 0) {
            return 1L;
        }
        long seconds = nanos / 1_000_000_000L + (nanos % 1_000_000_000L == 0 ? 0 : 1);
        return Math.max(1L, seconds);
    }
}
