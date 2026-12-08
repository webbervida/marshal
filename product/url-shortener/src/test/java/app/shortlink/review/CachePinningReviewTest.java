package app.shortlink.review;

import static org.assertj.core.api.Assertions.assertThat;

import app.shortlink.domain.IdempotencyClaim;
import app.shortlink.domain.IdempotentCreate;
import app.shortlink.domain.Link;
import app.shortlink.domain.LinkStore;
import app.shortlink.domain.OwnerId;
import app.shortlink.persistence.CachedRedirectLookup;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;

/**
 * REQ-036: cached codes must keep redirecting while the database is down. Uncached lookups that wait for a dead
 * database (virtual threads, as with spring.threads.virtual.enabled=true) must not stall a cached lookup.
 */
class CachePinningReviewTest {

    private static final Duration DB_TIMEOUT = Duration.ofSeconds(2);

    @Test
    void cachedLookupIsNotStalledByUncachedLookupsWaitingOnADeadDatabase() throws Exception {
        OutageStore store = new OutageStore();
        CachedRedirectLookup lookup =
                new CachedRedirectLookup(store, Duration.ofSeconds(30), 100_000, Clock.systemUTC());
        assertThat(lookup.find("warm123")).isPresent();
        store.down = true;

        int waiting = Runtime.getRuntime().availableProcessors() * 4;
        List<Thread> cold = new ArrayList<>();
        for (int i = 0; i < waiting; i++) {
            String code = "cold" + i;
            cold.add(Thread.ofVirtual().start(() -> {
                try {
                    lookup.find(code);
                } catch (IllegalStateException expected) {
                    // database down
                }
            }));
        }
        Thread.sleep(300); // let the uncached lookups reach the store

        CountDownLatch served = new CountDownLatch(1);
        long start = System.nanoTime();
        Thread hit = Thread.ofVirtual().start(() -> {
            lookup.find("warm123");
            served.countDown();
        });
        boolean inTime = served.await(1, TimeUnit.SECONDS);
        long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

        hit.join();
        for (Thread t : cold) {
            t.join();
        }
        assertThat(inTime)
                .as("cached lookup during outage took %d ms with %d uncached lookups waiting", millis, waiting)
                .isTrue();
    }

    /** Reads block like a connection-pool wait (parking, not busy), then fail. */
    private static final class OutageStore implements LinkStore {
        volatile boolean down;

        @Override
        public Optional<Link> findByCode(String code) {
            if (down) {
                long deadline = System.nanoTime() + DB_TIMEOUT.toNanos();
                while (System.nanoTime() < deadline) {
                    LockSupport.parkNanos(deadline - System.nanoTime());
                }
                throw new IllegalStateException("database down");
            }
            return Optional.of(
                    new Link(code, new OwnerId("alice"), "https://example.com/", null, false, Instant.EPOCH));
        }

        @Override
        public InsertOutcome insert(Link link, IdempotencyClaim claim) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<IdempotentCreate> findIdempotent(OwnerId owner, String idempotencyKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Link> findByOwner(OwnerId owner) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void disable(String code) {
            throw new UnsupportedOperationException();
        }
    }
}
