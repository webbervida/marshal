package app.shortlink.domain;

import java.util.Objects;

/** Owner-only click statistics of a link; reuses the ownership check of {@link LinkAdminService#get}. */
public final class LinkAnalyticsService {

    /** Maximum number of referrer hosts reported (REQ-033). */
    public static final int TOP_REFERRERS = 5;

    private final LinkAdminService admin;
    private final ClickStatsQuery statsQuery;

    /** @param statsQuery may be null when stats are not configured; {@link #stats} then throws. */
    public LinkAnalyticsService(LinkAdminService admin, ClickStatsQuery statsQuery) {
        this.admin = Objects.requireNonNull(admin, "admin");
        this.statsQuery = statsQuery;
    }

    /**
     * Owner-only click statistics: same 404/403 rules as {@link LinkAdminService#get}.
     *
     * @throws IllegalStateException no stats query is configured (checked first)
     * @throws LinkNotFoundException unknown code
     * @throws NotOwnerException the link belongs to another owner
     */
    public LinkStats stats(OwnerId owner, String code) {
        if (statsQuery == null) {
            throw new IllegalStateException("stats query not configured");
        }
        Link link = admin.get(owner, code);
        return statsQuery.statsFor(link.code(), TOP_REFERRERS);
    }
}
