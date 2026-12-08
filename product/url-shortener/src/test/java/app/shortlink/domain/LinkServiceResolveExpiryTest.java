package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** URL-301: resolve answers EXPIRED for expired links; check order unknown -> disabled -> expired. */
class LinkServiceResolveExpiryTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final OwnerId OWNER = new OwnerId("alice");

    private final MutableClock clock = new MutableClock(NOW);
    private final MapLookup lookup = new MapLookup();
    private final LinkService service = new LinkService(
            new UnusedStore(),
            new UrlPolicy("localhost", List.of()),
            new AliasPolicy(),
            new CodeGenerator(new Random(1)),
            lookup,
            clock);

    @Test
    void expiredLinkIsGoneWithReasonExpired() {
        lookup.put(link("exp1234", NOW.minusSeconds(1), false));

        assertThatThrownBy(() -> service.resolve("exp1234"))
                .isInstanceOfSatisfying(
                        LinkGoneException.class,
                        e -> assertThat(e.reason()).isEqualTo(LinkGoneException.Reason.EXPIRED))
                .hasMessage("This link has expired");
    }

    @Test
    void expiresAtEqualToNowIsExpired() {
        lookup.put(link("edge123", NOW, false));

        assertThatThrownBy(() -> service.resolve("edge123"))
                .isInstanceOfSatisfying(
                        LinkGoneException.class,
                        e -> assertThat(e.reason()).isEqualTo(LinkGoneException.Reason.EXPIRED));
    }

    @Test
    void linkTurnsExpiredOnceTheClockPassesExpiresAt() {
        lookup.put(link("soon123", NOW.plusSeconds(3), false));

        assertThat(service.resolve("soon123")).isEqualTo("https://example.com/soon123");

        clock.advance(Duration.ofSeconds(3));

        assertThatThrownBy(() -> service.resolve("soon123"))
                .isInstanceOfSatisfying(
                        LinkGoneException.class,
                        e -> assertThat(e.reason()).isEqualTo(LinkGoneException.Reason.EXPIRED));
    }

    @Test
    void unknownCodeIsNotFound() {
        assertThatThrownBy(() -> service.resolve("nope123")).isInstanceOf(LinkNotFoundException.class);
    }

    @Test
    void disabledAndExpiredIsReasonDisabled() {
        lookup.put(link("both123", NOW.minusSeconds(60), true));

        assertThatThrownBy(() -> service.resolve("both123"))
                .isInstanceOfSatisfying(
                        LinkGoneException.class,
                        e -> assertThat(e.reason()).isEqualTo(LinkGoneException.Reason.DISABLED));
    }

    @Test
    void disabledLiveLinkIsReasonDisabled() {
        lookup.put(link("off1234", NOW.plusSeconds(60), true));

        assertThatThrownBy(() -> service.resolve("off1234"))
                .isInstanceOfSatisfying(
                        LinkGoneException.class,
                        e -> assertThat(e.reason()).isEqualTo(LinkGoneException.Reason.DISABLED));
    }

    @Test
    void liveLinksAreReturned() {
        lookup.put(link("live123", NOW.plusNanos(1000), false));
        lookup.put(link("forever", null, false));

        assertThat(service.resolve("live123")).isEqualTo("https://example.com/live123");
        assertThat(service.resolve("forever")).isEqualTo("https://example.com/forever");
    }

    private static Link link(String code, Instant expiresAt, boolean disabled) {
        return new Link(code, OWNER, "https://example.com/" + code, expiresAt, disabled, NOW.minusSeconds(3600));
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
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
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static final class MapLookup implements RedirectLookup {
        private final Map<String, Link> links = new HashMap<>();

        void put(Link link) {
            links.put(link.code(), link);
        }

        @Override
        public Optional<Link> find(String code) {
            return Optional.ofNullable(links.get(code));
        }

        @Override
        public void evict(String code) {
            // nothing cached
        }
    }

    /** resolve only uses the redirect lookup. */
    private static final class UnusedStore implements LinkStore {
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
