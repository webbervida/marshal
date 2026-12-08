package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LinkAnalyticsServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final OwnerId ALICE = new OwnerId("alice");
    private static final OwnerId BOB = new OwnerId("bob");

    private final InMemoryLinkStore store = new InMemoryLinkStore();
    private final LinkAdminService admin = new LinkAdminService(store, new RecordingRedirectLookup());
    private final RecordingStatsQuery query = new RecordingStatsQuery();
    private final LinkAnalyticsService analytics = new LinkAnalyticsService(admin, query);

    @Test
    void constructorRefusesNullAdminButAcceptsNullQuery() {
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkAnalyticsService(null, query))
                .withMessage("admin");
        assertThat(new LinkAnalyticsService(admin, null)).isNotNull();
    }

    @Test
    void topReferrersIsFive() {
        assertThat(LinkAnalyticsService.TOP_REFERRERS).isEqualTo(5);
    }

    @Test
    void statsOfTheOwnersLinkComeFromTheQueryWithTopFiveReferrers() {
        put("a111111", ALICE);

        LinkStats stats = analytics.stats(ALICE, "a111111");

        assertThat(stats).isSameAs(query.answer);
        assertThat(query.calls).containsExactly("a111111#5");
    }

    @Test
    void statsOfAnUnknownCodeIsNotFound() {
        assertThatThrownBy(() -> analytics.stats(ALICE, "nope123")).isInstanceOf(LinkNotFoundException.class);
        assertThat(query.calls).isEmpty();
    }

    @Test
    void statsOfAnotherOwnersLinkIsForbidden() {
        put("a111111", ALICE);

        assertThatThrownBy(() -> analytics.stats(BOB, "a111111")).isInstanceOf(NotOwnerException.class);
        assertThat(query.calls).isEmpty();
    }

    @Test
    void missingQueryIsAnIllegalStateBeforeTheOwnershipCheck() {
        LinkAnalyticsService unconfigured = new LinkAnalyticsService(admin, null);
        put("a111111", ALICE);

        assertThatThrownBy(() -> unconfigured.stats(ALICE, "a111111"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("stats query not configured");
        assertThatThrownBy(() -> unconfigured.stats(BOB, "a111111"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("stats query not configured");
        assertThatThrownBy(() -> unconfigured.stats(ALICE, "nope123"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("stats query not configured");
        assertThat(store.codeLookups).isZero();
    }

    @Test
    void nullOwnerIsRefusedWithItsNameAndNothingIsQueried() {
        put("a777777", ALICE);

        assertThatNullPointerException()
                .isThrownBy(() -> analytics.stats(null, "a777777"))
                .withMessage("owner");
        assertThat(query.calls).isEmpty();
    }

    @Test
    void notFoundAndNotOwnerCarryTheirMessages() {
        put("a888888", ALICE);

        assertThatThrownBy(() -> analytics.stats(ALICE, "nope789"))
                .isInstanceOf(LinkNotFoundException.class)
                .hasMessage("No link with this code");
        assertThatThrownBy(() -> analytics.stats(BOB, "a888888"))
                .isInstanceOf(NotOwnerException.class)
                .hasMessage("The link belongs to another owner");
    }

    @Test
    void statsAreReturnedUnchangedFromTheQueryForTheStoredCode() {
        put("a999999", ALICE);
        LinkStats answer =
                new LinkStats("a999999", 3, List.of(), List.of(), new LinkStats.UserAgentCounts(1, 1, 1), List.of());
        LinkAnalyticsService withAnswer = new LinkAnalyticsService(admin, (code, top) -> answer);

        LinkStats stats = withAnswer.stats(ALICE, "a999999");

        assertThat(stats).isSameAs(answer);
        assertThat(stats.totalClicks()).isEqualTo(3L);
        assertThat(stats.userAgents().total()).isEqualTo(3L);
    }

    private void put(String code, OwnerId owner) {
        store.put(new Link(code, owner, "https://example.com/" + code, null, false, NOW));
    }

    private static final class RecordingStatsQuery implements ClickStatsQuery {
        final List<String> calls = new ArrayList<>();
        final LinkStats answer = LinkStats.empty("a111111");

        @Override
        public LinkStats statsFor(String code, int topReferrers) {
            calls.add(code + "#" + topReferrers);
            return answer;
        }
    }
}
