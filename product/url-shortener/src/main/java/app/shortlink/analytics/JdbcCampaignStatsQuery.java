package app.shortlink.analytics;

import app.shortlink.domain.CampaignStats;
import app.shortlink.domain.CampaignStatsQuery;
import app.shortlink.domain.OwnerId;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link CampaignStatsQuery} over {@code link} and {@code click} (ADR 0012, 0014). Both aggregates run in one read-only
 * REPEATABLE READ transaction, so the total (sum of per-link counts) equals the sum over days. The owner filter is in
 * SQL: a campaign the owner does not use yields zeros and empty lists. Both queries drive from
 * {@code link_owner_campaign_idx} and reach {@code click} only through {@code c.code = l.code}; they count
 * {@code c.clicked_at} so the click side stays an Index Only Scan on {@code (code, clicked_at)}.
 */
@Repository
public class JdbcCampaignStatsQuery implements CampaignStatsQuery {

    static final String BY_LINK = """
            SELECT l.code, count(c.clicked_at) AS clicks
            FROM link l LEFT JOIN click c ON c.code = l.code
            WHERE l.owner = :owner AND l.campaign = :campaign
            GROUP BY l.code
            ORDER BY l.code ASC
            """;

    static final String BY_DAY = """
            SELECT (c.clicked_at AT TIME ZONE 'UTC')::date AS day, count(c.clicked_at) AS clicks
            FROM link l JOIN click c ON c.code = l.code
            WHERE l.owner = :owner AND l.campaign = :campaign
            GROUP BY day
            ORDER BY day ASC
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public JdbcCampaignStatsQuery(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setReadOnly(true);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public CampaignStats statsFor(OwnerId owner, String campaign) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(campaign, "campaign");
        try {
            return Objects.requireNonNull(tx.execute(status -> query(owner.value(), campaign)), "campaign stats");
        } catch (TransactionException e) {
            // Begin/commit failures (no connection, pool exhausted, connection lost) are not DataAccessExceptions;
            // translate them so the route answers 503 unavailable like every other database failure.
            throw new DataAccessResourceFailureException("campaign stats transaction failed", e);
        }
    }

    private CampaignStats query(String owner, String campaign) {
        List<CampaignStats.LinkClicks> links = jdbc.sql(BY_LINK)
                .param("owner", owner)
                .param("campaign", campaign)
                .query((rs, row) -> new CampaignStats.LinkClicks(rs.getString("code"), rs.getLong("clicks")))
                .list();

        List<CampaignStats.DayClicks> days = jdbc.sql(BY_DAY)
                .param("owner", owner)
                .param("campaign", campaign)
                .query((rs, row) ->
                        new CampaignStats.DayClicks(rs.getObject("day", LocalDate.class), rs.getLong("clicks")))
                .list();

        long total =
                links.stream().mapToLong(CampaignStats.LinkClicks::totalClicks).sum();
        return new CampaignStats(campaign, total, days, links);
    }
}
