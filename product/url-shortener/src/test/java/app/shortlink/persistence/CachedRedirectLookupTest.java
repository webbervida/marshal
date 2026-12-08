package app.shortlink.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.shortlink.domain.IdempotencyClaim;
import app.shortlink.domain.IdempotentCreate;
import app.shortlink.domain.Link;
import app.shortlink.domain.LinkStore;
import app.shortlink.domain.OwnerId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class CachedRedirectLookupTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final Duration TTL = Duration.ofSeconds(30);
    private static final OwnerId ALICE = new OwnerId("alice");

    private final MutableClock clock = new MutableClock(NOW);
    private final StubStore store = new StubStore();
    private final CachedRedirectLookup lookup = new CachedRedirectLookup(store, TTL, 1_000, clock);

    @Test
    void secondHitWithinTtlIsServedFromCache() {
        store.put(link("abc1234", "https://example.com/a"));

        assertThat(lookup.find("abc1234")).map(Link::url).contains("https://example.com/a");
        clock.advance(Duration.ofSeconds(29));
        assertThat(lookup.find("abc1234")).map(Link::url).contains("https://example.com/a");

        assertThat(store.reads).isEqualTo(1);
    }

    @Test
    void entryExpiresAfterTtlViaTheClockTicker() {
        store.put(link("abc1234", "https://example.com/old"));
        lookup.find("abc1234");
        store.put(link("abc1234", "https://example.com/new"));

        clock.advance(TTL.minusMillis(1));
        assertThat(lookup.find("abc1234")).map(Link::url).contains("https://example.com/old");

        clock.advance(Duration.ofMillis(1));
        assertThat(lookup.find("abc1234")).map(Link::url).contains("https://example.com/new");
        assertThat(store.reads).isEqualTo(2);
    }

    @Test
    void ttlIsMeasuredFromWriteNotFromLastAccess() {
        store.put(link("abc1234", "https://example.com"));
        lookup.find("abc1234");
        for (int i = 0; i < 3; i++) {
            clock.advance(Duration.ofSeconds(10));
            lookup.find("abc1234");
        }
        // 30 s after the write the third access already re-read the store
        assertThat(store.reads).isEqualTo(2);
    }

    @Test
    void missesAreNotCached() {
        assertThat(lookup.find("later12")).isEmpty();
        store.put(link("later12", "https://example.com/late"));

        assertThat(lookup.find("later12")).map(Link::url).contains("https://example.com/late");
        assertThat(store.reads).isEqualTo(2);
    }

    @Test
    void evictForcesTheNextFindToReadTheStore() {
        store.put(link("abc1234", "https://example.com"));
        lookup.find("abc1234");
        store.put(disabled(link("abc1234", "https://example.com")));

        lookup.evict("abc1234");

        assertThat(lookup.find("abc1234")).map(Link::disabled).contains(true);
        assertThat(store.reads).isEqualTo(2);
    }

    @Test
    void evictOfAnUnknownCodeIsHarmless() {
        lookup.evict("nothing");
        assertThat(lookup.find("nothing")).isEmpty();
    }

    @Test
    void cachedCodeKeepsWorkingWhileTheDatabaseIsDownWithinTtl() {
        store.put(link("abc1234", "https://example.com/up"));
        lookup.find("abc1234");

        store.down = true;
        clock.advance(Duration.ofSeconds(29));

        assertThat(lookup.find("abc1234")).map(Link::url).contains("https://example.com/up");
    }

    @Test
    void uncachedCodeFailsWhileTheDatabaseIsDown() {
        store.down = true;

        assertThatThrownBy(() -> lookup.find("abc1234")).isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void cachedCodeFailsOnceTheTtlPassesWhileTheDatabaseIsDown() {
        store.put(link("abc1234", "https://example.com/up"));
        lookup.find("abc1234");
        store.down = true;

        clock.advance(TTL);

        assertThatThrownBy(() -> lookup.find("abc1234")).isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void rejectsNonPositiveTtl() {
        assertThatThrownBy(() -> new CachedRedirectLookup(store, Duration.ZERO, 10, clock))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Link link(String code, String url) {
        return new Link(code, ALICE, url, null, false, NOW);
    }

    private static Link disabled(Link l) {
        return new Link(l.code(), l.owner(), l.url(), l.expiresAt(), true, l.createdAt());
    }

    private static final class StubStore implements LinkStore {
        final Map<String, Link> links = new HashMap<>();
        int reads;
        boolean down;

        void put(Link link) {
            links.put(link.code(), link);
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
        public Optional<Link> findByCode(String code) {
            reads++;
            if (down) {
                throw new DataAccessResourceFailureException("database down");
            }
            return Optional.ofNullable(links.get(code));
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

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
