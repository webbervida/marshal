package app.shortlink.persistence;

import app.shortlink.domain.CreationRateLimiter;
import app.shortlink.domain.OwnerId;
import app.shortlink.domain.RateLimitedException;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * {@link CreationRateLimiter} on Bucket4j buckets stored in Postgres (table {@code rate_limit_bucket}, key = owner),
 * so every instance shares one bucket per owner (ADR 0002). Capacity N refilled all at once every minute, i.e. a fixed
 * window. Fails closed: when the bucket store cannot be reached, creation answers 503.
 */
public final class PostgresCreationRateLimiter implements CreationRateLimiter {

    static final Duration WINDOW = Duration.ofMinutes(1);
    private static final Logger log = LoggerFactory.getLogger(PostgresCreationRateLimiter.class);

    private final ProxyManager<String> buckets;
    private final Supplier<BucketConfiguration> configuration;

    public PostgresCreationRateLimiter(ProxyManager<String> buckets, int creationsPerMinute) {
        this.buckets = Objects.requireNonNull(buckets, "buckets");
        if (creationsPerMinute <= 0) {
            throw new IllegalArgumentException("creationsPerMinute must be positive");
        }
        BucketConfiguration config = configuration(creationsPerMinute);
        this.configuration = () -> config;
    }

    static BucketConfiguration configuration(int creationsPerMinute) {
        return BucketConfiguration.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(creationsPerMinute)
                        .refillIntervally(creationsPerMinute, WINDOW)
                        .build())
                .build();
    }

    @Override
    public void consume(OwnerId owner) {
        ConsumptionProbe probe;
        try {
            probe = buckets.builder().build(owner.value(), configuration).tryConsumeAndReturnRemaining(1);
        } catch (RuntimeException e) {
            log.warn("Rate limit store failed: {}", e.getClass().getSimpleName());
            throw new DataAccessResourceFailureException("rate limit store unavailable", e);
        }
        if (!probe.isConsumed()) {
            throw new RateLimitedException(RateLimitedException.secondsToWait(probe.getNanosToWaitForRefill()));
        }
    }
}
