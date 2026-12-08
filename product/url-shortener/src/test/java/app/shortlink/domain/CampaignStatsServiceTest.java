package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CampaignStatsServiceTest {

    private static final OwnerId ALICE = new OwnerId("alice");

    private final RecordingQuery query = new RecordingQuery();
    private final CampaignStatsService enabled = new CampaignStatsService(new CampaignPolicy(true), query);
    private final CampaignStatsService disabled = new CampaignStatsService(CampaignPolicy.disabled(), query);

    @Test
    void constructorRefusesNulls() {
        assertThatNullPointerException()
                .isThrownBy(() -> new CampaignStatsService(null, query))
                .withMessage("policy");
        assertThatNullPointerException()
                .isThrownBy(() -> new CampaignStatsService(new CampaignPolicy(true), null))
                .withMessage("query");
    }

    @Test
    void flagOffIsFeatureDisabledForValidAndInvalidCampaignsWithoutQuerying() {
        for (String campaign : new String[] {"Spring", "a.b", "", "x".repeat(65), null}) {
            assertThatThrownBy(() -> disabled.stats(ALICE, campaign)).isInstanceOf(FeatureDisabledException.class);
        }
        assertThat(query.calls).isEmpty();
    }

    @Test
    void flagOnInvalidCampaignIsInvalidInputWithoutQuerying() {
        for (String campaign : new String[] {"a.b", "", "a b", "é", "x".repeat(65), "ok\n", null}) {
            assertThatThrownBy(() -> enabled.stats(ALICE, campaign)).isInstanceOf(InvalidInputException.class);
        }
        assertThat(query.calls).isEmpty();
    }

    @Test
    void flagOnValidCampaignReturnsTheQueryAnswerForTheOwner() {
        String sixtyFour = "x".repeat(64);

        assertThat(enabled.stats(ALICE, "Spring_sale-2027")).isSameAs(query.answer);
        enabled.stats(ALICE, "a");
        enabled.stats(ALICE, sixtyFour);

        assertThat(query.calls).containsExactly("alice#Spring_sale-2027", "alice#a", "alice#" + sixtyFour);
    }

    @Test
    void campaignIsPassedCaseSensitive() {
        enabled.stats(ALICE, "Spring");
        enabled.stats(ALICE, "spring");

        assertThat(query.calls).containsExactly("alice#Spring", "alice#spring");
    }

    @Test
    void ownerIsRequired() {
        assertThatNullPointerException().isThrownBy(() -> enabled.stats(null, "Spring"));
        assertThat(query.calls).isEmpty();
    }

    @Test
    void nullOwnerIsRefusedWithItsNameEvenWithTheFlagOff() {
        assertThatNullPointerException()
                .isThrownBy(() -> enabled.stats(null, "Spring"))
                .withMessage("owner");
        assertThatNullPointerException()
                .isThrownBy(() -> disabled.stats(null, "Spring"))
                .withMessage("owner");
        assertThat(query.calls).isEmpty();
    }

    @Test
    void refusalsCarryTheirMessages() {
        assertThatThrownBy(() -> disabled.stats(ALICE, "Spring"))
                .isInstanceOf(FeatureDisabledException.class)
                .hasMessage("Not found");
        assertThatThrownBy(() -> enabled.stats(ALICE, "a.b"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("campaign must be 1-64 characters of [A-Za-z0-9_-]");
        assertThatThrownBy(() -> enabled.stats(ALICE, null))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("campaign must be 1-64 characters of [A-Za-z0-9_-]");
    }

    @Test
    void everyValidCampaignReturnsTheQueryAnswer() {
        assertThat(enabled.stats(ALICE, "a")).isSameAs(query.answer);
        assertThat(enabled.stats(ALICE, "x".repeat(64))).isSameAs(query.answer);
    }

    @Test
    void theAnswerOfTheQueryIsPassedThroughForTheCallingOwner() {
        OwnerId carol = new OwnerId("carol");
        CampaignStats answer = new CampaignStats(
                "Autumn",
                4,
                List.of(new CampaignStats.DayClicks(LocalDate.of(2026, 11, 30), 4)),
                List.of(new CampaignStats.LinkClicks("c1", 3), new CampaignStats.LinkClicks("c2", 1)));
        List<OwnerId> owners = new ArrayList<>();
        CampaignStatsService service = new CampaignStatsService(new CampaignPolicy(true), (owner, campaign) -> {
            owners.add(owner);
            return answer;
        });

        CampaignStats stats = service.stats(carol, "Autumn");

        assertThat(stats).isSameAs(answer);
        assertThat(stats.totalClicks()).isEqualTo(4L);
        assertThat(stats.links())
                .extracting(CampaignStats.LinkClicks::totalClicks)
                .containsExactly(3L, 1L);
        assertThat(owners).containsExactly(carol);
    }

    @Test
    void campaignStatsRefusesNullParts() {
        assertThatNullPointerException()
                .isThrownBy(() -> new CampaignStats(null, 0, List.of(), List.of()))
                .withMessage("campaign");
        assertThatNullPointerException()
                .isThrownBy(() -> new CampaignStats.DayClicks(null, 1))
                .withMessage("date");
        assertThatNullPointerException()
                .isThrownBy(() -> new CampaignStats.LinkClicks(null, 1))
                .withMessage("code");
    }

    @Test
    void campaignStatsRecordCopiesListsAndHasAnEmptyFactory() {
        List<CampaignStats.LinkClicks> links = new ArrayList<>(List.of(new CampaignStats.LinkClicks("a1", 2)));
        CampaignStats stats =
                new CampaignStats("c", 2, List.of(new CampaignStats.DayClicks(LocalDate.of(2026, 12, 1), 2)), links);
        links.clear();

        assertThat(stats.links()).hasSize(1);
        assertThat(CampaignStats.empty("c")).isEqualTo(new CampaignStats("c", 0, List.of(), List.of()));
    }

    private static final class RecordingQuery implements CampaignStatsQuery {
        final List<String> calls = new ArrayList<>();
        final CampaignStats answer = CampaignStats.empty("Spring_sale-2027");

        @Override
        public CampaignStats statsFor(OwnerId owner, String campaign) {
            calls.add(owner.value() + "#" + campaign);
            return answer;
        }
    }
}
