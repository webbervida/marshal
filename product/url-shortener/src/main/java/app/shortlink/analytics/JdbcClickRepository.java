package app.shortlink.analytics;

import app.shortlink.domain.ClickEvent;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

/** Batched inserts into {@code click}. Only privacy-reduced fields exist to be written (no IP, no query string). */
@Repository
public class JdbcClickRepository implements ClickRepository {

    private static final String INSERT = """
            INSERT INTO click (code, clicked_at, referrer_host, ua_class, visitor_hash)
            VALUES (:code, :clickedAt, :referrerHost, :uaClass, :visitorHash)
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcClickRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insertBatch(List<ClickEvent> clicks) {
        if (clicks.isEmpty()) {
            return;
        }
        SqlParameterSource[] rows =
                clicks.stream().map(JdbcClickRepository::params).toArray(SqlParameterSource[]::new);
        jdbc.batchUpdate(INSERT, rows);
    }

    private static SqlParameterSource params(ClickEvent click) {
        return new MapSqlParameterSource()
                .addValue("code", click.code(), Types.VARCHAR)
                .addValue(
                        "clickedAt",
                        OffsetDateTime.ofInstant(click.clickedAt(), ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("referrerHost", click.referrerHost(), Types.VARCHAR)
                .addValue("uaClass", click.userAgentClass().value(), Types.VARCHAR)
                .addValue("visitorHash", click.visitorHash(), Types.CHAR);
    }
}
