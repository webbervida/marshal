package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LinkStatsTest {

    @Test
    void userAgentTotalIsTheSumOfAllClasses() {
        assertThat(new LinkStats.UserAgentCounts(2, 3, 5).total()).isEqualTo(10L);
        assertThat(new LinkStats.UserAgentCounts(7, 0, 0).total()).isEqualTo(7L);
        assertThat(new LinkStats.UserAgentCounts(0, 4, 0).total()).isEqualTo(4L);
        assertThat(new LinkStats.UserAgentCounts(0, 0, 6).total()).isEqualTo(6L);
        assertThat(new LinkStats.UserAgentCounts(0, 0, 0).total()).isZero();
    }

    @Test
    void userAgentTotalUsesEveryClassWithItsOwnWeight() {
        // distinct powers of ten: any dropped, swapped or subtracted term changes the result
        assertThat(new LinkStats.UserAgentCounts(1, 10, 100).total()).isEqualTo(111L);
        assertThat(new LinkStats.UserAgentCounts(300, 20, 1).total()).isEqualTo(321L);
        assertThat(new LinkStats.UserAgentCounts(3_000_000_000L, 4_000_000_000L, 5L).total())
                .isEqualTo(7_000_000_005L);
    }

    @Test
    void recordsKeepTheirValues() {
        LocalDate day = LocalDate.of(2026, 6, 2);
        LinkStats stats = new LinkStats(
                "abc1237",
                9,
                List.of(new LinkStats.DayClicks(day, 9)),
                List.of(new LinkStats.ReferrerClicks("news.example.com", 4)),
                new LinkStats.UserAgentCounts(5, 3, 1),
                List.of(new LinkStats.DayVisitors(day, 2)));

        assertThat(stats.totalClicks()).isEqualTo(9L);
        assertThat(stats.clicksByDay()).containsExactly(new LinkStats.DayClicks(day, 9));
        assertThat(stats.topReferrers()).singleElement().satisfies(r -> {
            assertThat(r.host()).isEqualTo("news.example.com");
            assertThat(r.clicks()).isEqualTo(4L);
        });
        assertThat(stats.uniqueVisitorsByDay()).singleElement().satisfies(v -> {
            assertThat(v.date()).isEqualTo(day);
            assertThat(v.visitors()).isEqualTo(2L);
        });
        assertThat(stats.userAgents().total()).isEqualTo(stats.totalClicks());
    }

    @Test
    void emptyStatsHaveNoClicks() {
        LinkStats stats = LinkStats.empty("abc1234");

        assertThat(stats.code()).isEqualTo("abc1234");
        assertThat(stats.totalClicks()).isZero();
        assertThat(stats.clicksByDay()).isEmpty();
        assertThat(stats.topReferrers()).isEmpty();
        assertThat(stats.uniqueVisitorsByDay()).isEmpty();
        assertThat(stats.userAgents()).isEqualTo(new LinkStats.UserAgentCounts(0, 0, 0));
    }

    @Test
    void listsAreCopied() {
        List<LinkStats.DayClicks> days = new ArrayList<>(List.of(new LinkStats.DayClicks(LocalDate.of(2026, 6, 1), 3)));
        LinkStats stats =
                new LinkStats("abc1235", 3, days, List.of(), new LinkStats.UserAgentCounts(3, 0, 0), List.of());

        days.clear();

        assertThat(stats.clicksByDay()).containsExactly(new LinkStats.DayClicks(LocalDate.of(2026, 6, 1), 3));
    }

    @Test
    void requiredPartsAreChecked() {
        assertThatNullPointerException()
                .isThrownBy(() ->
                        new LinkStats(null, 0, List.of(), List.of(), new LinkStats.UserAgentCounts(0, 0, 0), List.of()))
                .withMessage("code");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkStats("abc1236", 0, List.of(), List.of(), null, List.of()))
                .withMessage("userAgents");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkStats.DayClicks(null, 1))
                .withMessage("date");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkStats.ReferrerClicks(null, 1))
                .withMessage("host");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkStats.DayVisitors(null, 1))
                .withMessage("date");
    }
}
