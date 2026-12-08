package app.shortlink.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import app.shortlink.domain.OwnerId;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** Unit checks; the behaviour against Postgres is covered by RateLimitAcrossInstancesHttpTest and the contract. */
class PostgresCreationRateLimiterTest {

    @SuppressWarnings("unchecked")
    private static ProxyManager<String> proxyManager() {
        return mock(ProxyManager.class);
    }

    @Test
    void bucketHoldsTheConfiguredCapacityRefilledOncePerMinute() {
        BucketConfiguration config = PostgresCreationRateLimiter.configuration(60);

        assertEquals(1, config.getBandwidths().length);
        assertEquals(60, config.getBandwidths()[0].getCapacity());
        assertEquals(60, config.getBandwidths()[0].getRefillTokens());
        assertEquals(Duration.ofMinutes(1).toNanos(), config.getBandwidths()[0].getRefillPeriodNanos());
        assertEquals(false, config.getBandwidths()[0].isGready());
    }

    @Test
    void storeFailureFailsClosedAsDataAccessException() {
        ProxyManager<String> buckets = proxyManager();
        when(buckets.builder()).thenThrow(new IllegalStateException("connection refused"));
        PostgresCreationRateLimiter limiter = new PostgresCreationRateLimiter(buckets, 60);

        assertThrows(DataAccessException.class, () -> limiter.consume(new OwnerId("alice")));
    }

    @Test
    void capacityMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new PostgresCreationRateLimiter(proxyManager(), 0));
    }
}
