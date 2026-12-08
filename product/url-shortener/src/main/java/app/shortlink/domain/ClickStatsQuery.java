package app.shortlink.domain;

/** Port: aggregates stored clicks of one code (see {@link LinkStats} for ordering rules). */
public interface ClickStatsQuery {

    /** Stats of the code with at most {@code topReferrers} referrer hosts; empty lists and zeros when no clicks. */
    LinkStats statsFor(String code, int topReferrers);
}
