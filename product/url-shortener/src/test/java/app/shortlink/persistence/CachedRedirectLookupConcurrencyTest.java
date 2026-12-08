package app.shortlink.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import app.shortlink.domain.IdempotencyClaim;
import app.shortlink.domain.IdempotentCreate;
import app.shortlink.domain.Link;
import app.shortlink.domain.LinkStore;
import app.shortlink.domain.OwnerId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class CachedRedirectLookupConcurrencyTest {

    private static final OwnerId ALICE = new OwnerId("alice");

    @Test
    void evictDuringAnInFlightLoadDoesNotLeaveTheStaleLinkCached() throws Exception {
        GatedStore store = new GatedStore();
        CachedRedirectLookup lookup = new CachedRedirectLookup(store, Duration.ofSeconds(30), 100, Clock.systemUTC());

        AtomicReference<Optional<Link>> first = new AtomicReference<>();
        Thread reader = Thread.ofVirtual().start(() -> first.set(lookup.find("abc1234")));
        assertThat(store.entered.await(2, TimeUnit.SECONDS)).isTrue();

        // the link is disabled and evicted while the first read (which saw it enabled) is still in flight
        store.disabled.set(true);
        lookup.evict("abc1234");
        store.release.countDown();
        reader.join();

        assertThat(first.get()).map(Link::disabled).contains(false);
        assertThat(lookup.find("abc1234")).map(Link::disabled).contains(true);
    }

    @Test
    void concurrentFindsForOneCodeShareTheInFlightLoad() throws Exception {
        GatedStore store = new GatedStore();
        CachedRedirectLookup lookup = new CachedRedirectLookup(store, Duration.ofSeconds(30), 100, Clock.systemUTC());

        Thread a = Thread.ofVirtual().start(() -> lookup.find("abc1234"));
        assertThat(store.entered.await(2, TimeUnit.SECONDS)).isTrue();
        Thread b = Thread.ofVirtual().start(() -> lookup.find("abc1234"));
        Thread.sleep(100);
        store.release.countDown();
        a.join();
        b.join();

        assertThat(store.reads.get()).isEqualTo(1);
    }

    @Test
    void ttlRunsFromTheLoadEvenIfTheClockMovesRightAfterTheCallerSeesTheResult() {
        // Caffeine registers a completed async load in a callback that can lag behind the caller; the TTL must
        // still be measured from the load, so advancing the clock immediately afterwards must expire the entry.
        for (int i = 0; i < 500; i++) {
            AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-06-01T12:00:00Z"));
            Clock clock = new Clock() {
                @Override
                public java.time.ZoneId getZone() {
                    return java.time.ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(java.time.ZoneId zone) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Instant instant() {
                    return now.get();
                }
            };
            AtomicInteger reads = new AtomicInteger();
            GatedStore store = new GatedStore();
            store.release.countDown();
            LinkStore counting = new DelegatingStore(store, reads);
            CachedRedirectLookup lookup = new CachedRedirectLookup(counting, Duration.ofSeconds(30), 100, clock);

            lookup.find("abc1234");
            now.set(now.get().plusSeconds(30));
            lookup.find("abc1234");

            assertThat(reads.get()).as("iteration %d", i).isEqualTo(2);
        }
    }

    @Test
    void aMissIsNeverServedToALaterCallEvenBeforeCaffeineRemovesIt() {
        for (int i = 0; i < 500; i++) {
            GatedStore gated = new GatedStore();
            gated.release.countDown();
            gated.missing.set(true);
            CachedRedirectLookup lookup =
                    new CachedRedirectLookup(gated, Duration.ofSeconds(30), 100, Clock.systemUTC());

            assertThat(lookup.find("later12")).isEmpty();
            gated.missing.set(false);
            assertThat(lookup.find("later12")).as("iteration %d", i).isPresent();
        }
    }

    @Test
    void aFailureIsNeverServedToALaterCall() {
        for (int i = 0; i < 500; i++) {
            GatedStore gated = new GatedStore();
            gated.release.countDown();
            gated.down.set(true);
            CachedRedirectLookup lookup =
                    new CachedRedirectLookup(gated, Duration.ofSeconds(30), 100, Clock.systemUTC());

            org.assertj.core.api.Assertions.assertThatThrownBy(() -> lookup.find("abc1234"))
                    .isInstanceOf(IllegalStateException.class);
            gated.down.set(false);
            assertThat(lookup.find("abc1234")).as("iteration %d", i).isPresent();
        }
    }

    private record DelegatingStore(LinkStore delegate, AtomicInteger reads) implements LinkStore {
        @Override
        public Optional<Link> findByCode(String code) {
            reads.incrementAndGet();
            return delegate.findByCode(code);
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

    /** The first read snapshots the link state, then blocks until released. */
    private static final class GatedStore implements LinkStore {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicBoolean disabled = new AtomicBoolean();
        final AtomicBoolean missing = new AtomicBoolean();
        final AtomicBoolean down = new AtomicBoolean();
        final AtomicInteger reads = new AtomicInteger();

        @Override
        public Optional<Link> findByCode(String code) {
            if (down.get()) {
                throw new IllegalStateException("database down");
            }
            if (missing.get()) {
                return Optional.empty();
            }
            boolean snapshot = disabled.get();
            Link link = new Link(code, ALICE, "https://example.com/", null, snapshot, Instant.EPOCH);
            if (reads.incrementAndGet() == 1) {
                entered.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return Optional.of(link);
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
