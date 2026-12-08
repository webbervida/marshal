package app.shortlink.analytics;

import app.shortlink.domain.ClickStatsQuery;
import app.shortlink.domain.LinkStats;
import app.shortlink.domain.UserAgentClass;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link ClickStatsQuery} over {@code click}. The three aggregates run in one read-only REPEATABLE READ transaction,
 * so totals, per-day counts and referrers come from the same snapshot. Days are UTC dates, ascending.
 */
@Repository
public class JdbcClickStatsQuery implements ClickStatsQuery {

    private static final String BY_USER_AGENT = """
            SELECT ua_class, count(*) AS clicks
            FROM click WHERE code = :code
            GROUP BY ua_class
            """;

    private static final String BY_DAY = """
            SELECT (clicked_at AT TIME ZONE 'UTC')::date AS day,
                   count(*) AS clicks,
                   count(DISTINCT visitor_hash) AS visitors
            FROM click WHERE code = :code
            GROUP BY day
            ORDER BY day ASC
            """;

    private static final String TOP_REFERRERS = """
            SELECT referrer_host, count(*) AS clicks
            FROM click WHERE code = :code AND referrer_host IS NOT NULL
            GROUP BY referrer_host
            ORDER BY clicks DESC, referrer_host COLLATE "C" ASC
            LIMIT :limit
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public JdbcClickStatsQuery(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setReadOnly(true);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public LinkStats statsFor(String code, int topReferrers) {
        return Objects.requireNonNull(tx.execute(status -> query(code, topReferrers)), "stats");
    }

    private LinkStats query(String code, int topReferrers) {
        Map<UserAgentClass, Long> agents = new EnumMap<>(UserAgentClass.class);
        jdbc.sql(BY_USER_AGENT).param("code", code).query(rs -> {
            agents.merge(UserAgentClass.fromValue(rs.getString("ua_class")), rs.getLong("clicks"), Long::sum);
        });
        LinkStats.UserAgentCounts userAgents = new LinkStats.UserAgentCounts(
                agents.getOrDefault(UserAgentClass.BROWSER, 0L),
                agents.getOrDefault(UserAgentClass.BOT, 0L),
                agents.getOrDefault(UserAgentClass.OTHER, 0L));

        List<LinkStats.DayClicks> clicksByDay = new ArrayList<>();
        List<LinkStats.DayVisitors> visitorsByDay = new ArrayList<>();
        jdbc.sql(BY_DAY).param("code", code).query(rs -> {
            LocalDate day = rs.getObject("day", LocalDate.class);
            clicksByDay.add(new LinkStats.DayClicks(day, rs.getLong("clicks")));
            visitorsByDay.add(new LinkStats.DayVisitors(day, rs.getLong("visitors")));
        });

        List<LinkStats.ReferrerClicks> referrers = jdbc.sql(TOP_REFERRERS)
                .param("code", code)
                .param("limit", topReferrers)
                .query((rs, row) -> new LinkStats.ReferrerClicks(rs.getString("referrer_host"), rs.getLong("clicks")))
                .list();

        return new LinkStats(code, userAgents.total(), clicksByDay, referrers, userAgents, visitorsByDay);
    }
}
