package app.shortlink.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * DESIGN "N-1 compatibility" (HOUSE-RULES 5): the SQL of the previous release (JdbcLinkStore, JdbcClickRepository,
 * JdbcClickStatsQuery before URL-303), copied verbatim, runs unchanged on the schema migrated by V6/V7.
 */
@SpringBootTest
class SchemaN1CompatibilityTest {

    // ------------------------------------------------ N-1 JdbcLinkStore, verbatim

    private static final String N1_LINK_INSERT = """
            INSERT INTO link (code, owner, target_url, expires_at, disabled, created_at)
            VALUES (:code, :owner, :url, :expiresAt, :disabled, :createdAt)
            ON CONFLICT (code) DO NOTHING
            """;

    private static final String N1_INSERT_IDEMPOTENCY = """
            INSERT INTO idempotency_key (owner, idem_key, request_hash, link_code, created_at)
            VALUES (:owner, :key, :hash, :code, :createdAt)
            ON CONFLICT (owner, idem_key) DO NOTHING
            """;

    private static final String N1_SELECT =
            "SELECT code, owner, target_url, expires_at, disabled, created_at FROM link ";

    private static final String N1_SELECT_IDEMPOTENT = """
            SELECT i.request_hash, l.code, l.owner, l.target_url, l.expires_at, l.disabled, l.created_at
            FROM idempotency_key i JOIN link l ON l.code = i.link_code
            WHERE i.owner = :owner AND i.idem_key = :key
            """;

    private static final String N1_DISABLE = "UPDATE link SET disabled = true WHERE code = :code AND NOT disabled";

    // ------------------------------------------------ N-1 JdbcClickRepository / JdbcClickStatsQuery, verbatim

    private static final String N1_CLICK_INSERT = """
            INSERT INTO click (code, clicked_at, referrer_host, ua_class, visitor_hash)
            VALUES (:code, :clickedAt, :referrerHost, :uaClass, :visitorHash)
            """;

    private static final String N1_BY_USER_AGENT = """
            SELECT ua_class, count(*) AS clicks
            FROM click WHERE code = :code
            GROUP BY ua_class
            """;

    private static final String N1_BY_DAY = """
            SELECT (clicked_at AT TIME ZONE 'UTC')::date AS day,
                   count(*) AS clicks,
                   count(DISTINCT visitor_hash) AS visitors
            FROM click WHERE code = :code
            GROUP BY day
            ORDER BY day ASC
            """;

    private static final String N1_TOP_REFERRERS = """
            SELECT referrer_host, count(*) AS clicks
            FROM click WHERE code = :code AND referrer_host IS NOT NULL
            GROUP BY referrer_host
            ORDER BY clicks DESC, referrer_host COLLATE "C" ASC
            LIMIT :limit
            """;

    private static final OffsetDateTime CREATED = OffsetDateTime.of(2026, 12, 1, 10, 0, 0, 0, ZoneOffset.UTC);
    private static final String HASH = "a".repeat(64);

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NamedParameterJdbcTemplate named;

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private int n1Insert(String code, String owner) {
        return jdbc.sql(N1_LINK_INSERT)
                .param("code", code)
                .param("owner", owner)
                .param("url", "https://example.com/" + code)
                .param("expiresAt", null)
                .param("disabled", false)
                .param("createdAt", CREATED)
                .update();
    }

    @Test
    void n1LinkInsertLeavesCampaignNullAndPassesTheCheck() {
        String code = unique("n1i");
        String owner = unique("own");

        assertThat(n1Insert(code, owner)).isEqualTo(1);
        assertThat(n1Insert(code, owner)).isZero(); // ON CONFLICT still behaves

        assertThat(jdbc.sql("SELECT count(*) FROM link WHERE code = :code AND campaign IS NULL")
                        .param("code", code)
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);
    }

    @Test
    void n1SelectsAndUpdateReadTheSameColumnsAsBefore() {
        String code = unique("n1s");
        String owner = unique("own");
        n1Insert(code, owner);
        // a row written by the new release, with a campaign
        String tagged = unique("n1t");
        jdbc.sql("INSERT INTO link (code, owner, target_url, disabled, created_at, campaign)"
                        + " VALUES (:code, :owner, 'https://example.com/t', false, :createdAt, 'Spring')")
                .param("code", tagged)
                .param("owner", owner)
                .param("createdAt", CREATED.plusSeconds(1))
                .update();

        List<Map<String, Object>> byOwner = jdbc.sql(N1_SELECT + "WHERE owner = :owner ORDER BY created_at, code")
                .param("owner", owner)
                .query()
                .listOfRows();
        assertThat(byOwner).hasSize(2);
        assertThat(byOwner.get(0).keySet())
                .containsExactly("code", "owner", "target_url", "expires_at", "disabled", "created_at");
        assertThat(byOwner).extracting(row -> row.get("code")).containsExactly(code, tagged);

        assertThat(jdbc.sql(N1_SELECT + "WHERE code = :code")
                        .param("code", tagged)
                        .query()
                        .listOfRows())
                .hasSize(1);

        assertThat(jdbc.sql(N1_DISABLE).param("code", tagged).update()).isEqualTo(1);
        assertThat(jdbc.sql(N1_DISABLE).param("code", tagged).update()).isZero();
    }

    @Test
    void n1IdempotencyInsertAndLookupWork() {
        String code = unique("n1k");
        String owner = unique("own");
        String key = unique("key");
        n1Insert(code, owner);

        assertThat(jdbc.sql(N1_INSERT_IDEMPOTENCY)
                        .param("owner", owner)
                        .param("key", key)
                        .param("hash", HASH)
                        .param("code", code)
                        .param("createdAt", CREATED)
                        .update())
                .isEqualTo(1);

        List<Map<String, Object>> rows = jdbc.sql(N1_SELECT_IDEMPOTENT)
                .param("owner", owner)
                .param("key", key)
                .query()
                .listOfRows();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("request_hash", HASH).containsEntry("code", code);
    }

    @Test
    void n1ClickInsertAndStatsQueriesWork() {
        String code = unique("n1c");
        SqlParameterSource[] clicks = {click(code, "news.example.com", "browser"), click(code, null, "bot")};
        int[] counts = named.batchUpdate(N1_CLICK_INSERT, clicks);
        assertThat(counts).hasSize(2);

        Map<String, Long> agents = new HashMap<>();
        jdbc.sql(N1_BY_USER_AGENT).param("code", code).query(rs -> {
            agents.put(rs.getString("ua_class"), rs.getLong("clicks"));
        });
        assertThat(agents).containsEntry("browser", 1L).containsEntry("bot", 1L);

        List<Map<String, Object>> days =
                jdbc.sql(N1_BY_DAY).param("code", code).query().listOfRows();
        assertThat(days).hasSize(1);
        assertThat(jdbc.sql(N1_BY_DAY)
                        .param("code", code)
                        .query((rs, row) -> rs.getObject("day", LocalDate.class))
                        .single())
                .isEqualTo(LocalDate.of(2026, 12, 1));

        List<Map<String, Object>> referrers = jdbc.sql(N1_TOP_REFERRERS)
                .param("code", code)
                .param("limit", 5)
                .query()
                .listOfRows();
        assertThat(referrers).hasSize(1);
        assertThat(referrers.get(0)).containsEntry("referrer_host", "news.example.com");
    }

    @Test
    void migrationsAddOnlyTheNullableColumnTheNotValidCheckAndTheIndex() {
        Map<String, Object> column = jdbc.sql("SELECT is_nullable, data_type, column_default, collation_name"
                        + " FROM information_schema.columns WHERE table_name = 'link' AND column_name = 'campaign'")
                .query()
                .singleRow();
        assertThat(column).containsEntry("is_nullable", "YES").containsEntry("data_type", "text");
        assertThat(column.get("column_default")).isNull();
        assertThat(column.get("collation_name")).isEqualTo("C");

        Boolean validated = jdbc.sql("SELECT convalidated FROM pg_constraint WHERE conname = 'link_campaign_format'")
                .query(Boolean.class)
                .single();
        assertThat(validated).isFalse();

        Map<String, Object> index = jdbc.sql("SELECT i.indisvalid, pg_get_indexdef(i.indexrelid) AS def"
                        + " FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid"
                        + " WHERE c.relname = 'link_owner_campaign_idx'")
                .query()
                .singleRow();
        assertThat(index.get("indisvalid")).isEqualTo(true);
        assertThat((String) index.get("def")).contains("(owner, campaign)").contains("campaign IS NOT NULL");
    }

    @Test
    void checkConstraintRejectsMalformedCampaignsOnNewRows() {
        String code = unique("n1x");
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO link (code, owner, target_url, disabled, created_at, campaign)"
                                + " VALUES (:code, 'o', 'https://example.com/x', false, :createdAt, 'a.b')")
                        .param("code", code)
                        .param("createdAt", CREATED)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static SqlParameterSource click(String code, String referrerHost, String uaClass) {
        return new MapSqlParameterSource()
                .addValue("code", code, Types.VARCHAR)
                .addValue("clickedAt", CREATED, Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("referrerHost", referrerHost, Types.VARCHAR)
                .addValue("uaClass", uaClass, Types.VARCHAR)
                .addValue("visitorHash", HASH, Types.CHAR);
    }
}
