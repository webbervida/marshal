package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** URL-302: LinkService is a facade; its constructors keep their null checks and every method delegates. */
class LinkServiceFacadeTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final OwnerId ALICE = new OwnerId("alice");
    private static final OwnerId BOB = new OwnerId("bob");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final InMemoryLinkStore store = new InMemoryLinkStore();
    private final RecordingRedirectLookup lookup = new RecordingRedirectLookup();
    private final UrlPolicy urlPolicy = new UrlPolicy("localhost", List.of());
    private final AliasPolicy aliasPolicy = new AliasPolicy();
    private final CodeGenerator codes = new CodeGenerator(new Random(3));
    private final LinkStats answer = LinkStats.empty("a111111");
    private final ClickStatsQuery query = (code, top) -> top == 5 ? answer : LinkStats.empty(code);
    private final LinkService service = new LinkService(store, urlPolicy, aliasPolicy, codes, lookup, clock, query);

    @Test
    void sevenArgConstructorChecksEveryPortButTheStatsQuery() {
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(null, urlPolicy, aliasPolicy, codes, lookup, clock, query))
                .withMessage("store");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(store, null, aliasPolicy, codes, lookup, clock, query))
                .withMessage("urlPolicy");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(store, urlPolicy, null, codes, lookup, clock, query))
                .withMessage("aliasPolicy");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(store, urlPolicy, aliasPolicy, null, lookup, clock, query))
                .withMessage("codeGenerator");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(store, urlPolicy, aliasPolicy, codes, null, clock, query))
                .withMessage("redirectLookup");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(store, urlPolicy, aliasPolicy, codes, lookup, null, query))
                .withMessage("clock");
        assertThat(new LinkService(store, urlPolicy, aliasPolicy, codes, lookup, clock, null))
                .isNotNull();
    }

    @Test
    void nullChecksRunInParameterOrder() {
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(null, null, null, null, null, null))
                .withMessage("store");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(store, null, null, null, null, null))
                .withMessage("urlPolicy");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(store, urlPolicy, aliasPolicy, null, null, null))
                .withMessage("codeGenerator");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkService(store, urlPolicy, aliasPolicy, codes, null, null))
                .withMessage("redirectLookup");
    }

    @Test
    void sixArgConstructorHasNoStatsQuery() {
        LinkService noStats = new LinkService(store, urlPolicy, aliasPolicy, codes, lookup, clock);
        store.put(new Link("a111111", ALICE, "https://example.com/a", null, false, NOW));

        assertThatThrownBy(() -> noStats.stats(ALICE, "a111111"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("stats query not configured");
    }

    @Test
    void constantsAliasTheServices() {
        assertThat(LinkService.MAX_CODE_ATTEMPTS)
                .isEqualTo(LinkCreationService.MAX_CODE_ATTEMPTS)
                .isEqualTo(5);
        assertThat(LinkService.MAX_IDEMPOTENCY_KEY_LENGTH)
                .isEqualTo(LinkValidationService.MAX_IDEMPOTENCY_KEY_LENGTH)
                .isEqualTo(255);
        assertThat(LinkService.TOP_REFERRERS)
                .isEqualTo(LinkAnalyticsService.TOP_REFERRERS)
                .isEqualTo(5);
        assertThat(LinkService.MIN_EXPIRES_AT).isEqualTo(LinkValidationService.MIN_EXPIRES_AT);
        assertThat(LinkService.MAX_EXPIRES_AT).isEqualTo(LinkValidationService.MAX_EXPIRES_AT);
    }

    @Test
    void requestHashDelegates() {
        Instant at = Instant.parse("2027-01-01T00:00:00Z");
        assertThat(LinkService.requestHash("https://e.com", "al", at))
                .isEqualTo(LinkValidationService.requestHash("https://e.com", "al", at))
                .isEqualTo(Sha256.hex("https://e.com|al|2027-01-01T00:00:00Z"));
    }

    @Test
    void createDelegatesWithAndWithoutKey() {
        CreateLinkResult plain = service.create(ALICE, new CreateLinkCommand("https://example.com/p", null, null));
        CreateLinkResult keyed =
                service.create(ALICE, new CreateLinkCommand("https://example.com/k", "keyed1", null), "k1");
        CreateLinkResult replay =
                service.create(ALICE, new CreateLinkCommand("https://example.com/k", "keyed1", null), "k1");

        assertThat(plain.created()).isTrue();
        assertThat(store.links).containsValue(plain.link());
        assertThat(store.attemptedClaims.get(0)).isNull();
        assertThat(keyed.created()).isTrue();
        assertThat(keyed.link().code()).isEqualTo("keyed1");
        assertThat(replay.created()).isFalse();
        assertThat(replay.link()).isEqualTo(keyed.link());
    }

    @Test
    void listGetAndDisableDelegateToAdmin() {
        Link link = new Link("a111111", ALICE, "https://example.com/a", null, false, NOW);
        store.put(link);

        assertThat(service.list(ALICE)).containsExactly(link);
        assertThat(service.get(ALICE, "a111111")).isEqualTo(link);
        assertThatThrownBy(() -> service.get(BOB, "a111111")).isInstanceOf(NotOwnerException.class);

        service.disable(ALICE, "a111111");

        assertThat(store.disabledCodes).containsExactly("a111111");
        assertThat(lookup.evicted).containsExactly("a111111");
    }

    @Test
    void resolveDelegatesToResolution() {
        lookup.put(new Link("r111111", ALICE, "https://example.com/r", null, false, NOW));

        assertThat(service.resolve("r111111")).isEqualTo("https://example.com/r");
        assertThatThrownBy(() -> service.resolve("nope123")).isInstanceOf(LinkNotFoundException.class);
    }

    @Test
    void statsDelegatesToAnalytics() {
        store.put(new Link("a111111", ALICE, "https://example.com/a", null, false, NOW));

        assertThat(service.stats(ALICE, "a111111")).isSameAs(answer);
        assertThatThrownBy(() -> service.stats(BOB, "a111111")).isInstanceOf(NotOwnerException.class);
        assertThatThrownBy(() -> service.stats(ALICE, "nope123")).isInstanceOf(LinkNotFoundException.class);
    }
}
