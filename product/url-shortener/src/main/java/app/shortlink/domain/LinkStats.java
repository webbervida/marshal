package app.shortlink.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Click statistics of one link. Per-day lists are ascending by UTC date and hold only days with clicks; topReferrers
 * is by clicks descending (then host ascending) and leaves out clicks without a referrer.
 */
public record LinkStats(
        String code,
        long totalClicks,
        List<DayClicks> clicksByDay,
        List<ReferrerClicks> topReferrers,
        UserAgentCounts userAgents,
        List<DayVisitors> uniqueVisitorsByDay) {

    public LinkStats {
        Objects.requireNonNull(code, "code");
        clicksByDay = List.copyOf(clicksByDay);
        topReferrers = List.copyOf(topReferrers);
        Objects.requireNonNull(userAgents, "userAgents");
        uniqueVisitorsByDay = List.copyOf(uniqueVisitorsByDay);
    }

    /** Stats of a link without clicks. */
    public static LinkStats empty(String code) {
        return new LinkStats(code, 0, List.of(), List.of(), new UserAgentCounts(0, 0, 0), List.of());
    }

    public record DayClicks(LocalDate date, long clicks) {
        public DayClicks {
            Objects.requireNonNull(date, "date");
        }
    }

    public record ReferrerClicks(String host, long clicks) {
        public ReferrerClicks {
            Objects.requireNonNull(host, "host");
        }
    }

    public record DayVisitors(LocalDate date, long visitors) {
        public DayVisitors {
            Objects.requireNonNull(date, "date");
        }
    }

    public record UserAgentCounts(long browser, long bot, long other) {
        public long total() {
            return browser + bot + other;
        }
    }
}
