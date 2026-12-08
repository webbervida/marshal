package app.shortlink.api;

import app.shortlink.domain.LinkStats;
import java.util.List;

/**
 * {code, totalClicks, clicksByDay: [{date, clicks}], topReferrers: [{host, clicks}], userAgents: {browser, bot,
 * other}, uniqueVisitorsByDay: [{date, visitors}]}; dates are UTC {@code YYYY-MM-DD}.
 */
public record StatsResponse(
        String code,
        long totalClicks,
        List<DayClicks> clicksByDay,
        List<Referrer> topReferrers,
        UserAgents userAgents,
        List<DayVisitors> uniqueVisitorsByDay) {

    public record DayClicks(String date, long clicks) {}

    public record Referrer(String host, long clicks) {}

    public record UserAgents(long browser, long bot, long other) {}

    public record DayVisitors(String date, long visitors) {}

    static StatsResponse from(LinkStats stats) {
        return new StatsResponse(
                stats.code(),
                stats.totalClicks(),
                stats.clicksByDay().stream()
                        .map(d -> new DayClicks(d.date().toString(), d.clicks()))
                        .toList(),
                stats.topReferrers().stream()
                        .map(r -> new Referrer(r.host(), r.clicks()))
                        .toList(),
                new UserAgents(
                        stats.userAgents().browser(),
                        stats.userAgents().bot(),
                        stats.userAgents().other()),
                stats.uniqueVisitorsByDay().stream()
                        .map(d -> new DayVisitors(d.date().toString(), d.visitors()))
                        .toList());
    }
}
