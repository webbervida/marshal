package app.shortlink.api;

import static org.assertj.core.api.Assertions.assertThat;

import app.shortlink.support.HttpTestBase;
import io.restassured.path.json.JsonPath;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Stats over clicks seeded directly in the click table, so several UTC days, tie-breaks and visitor counts can be
 * checked without controlling the Clock (REQ-032..REQ-034).
 */
class StatsQueryHttpTest extends HttpTestBase {

    @Autowired
    JdbcClient jdbc;

    private String newLink(String key) {
        return post(key, "{\"url\":\"https://example.org/stats\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
    }

    private void seed(String code, String at, String referrerHost, String uaClass, String visitor) {
        jdbc.sql("""
                        INSERT INTO click (code, clicked_at, referrer_host, ua_class, visitor_hash)
                        VALUES (:code, :at, :host, :ua, :visitor)
                        """)
                .param("code", code)
                .param("at", OffsetDateTime.parse(at))
                .param("host", referrerHost)
                .param("ua", uaClass)
                .param("visitor", visitor.repeat(64))
                .update();
    }

    private JsonPath stats(String key, String code) {
        return get(key, "/api/v1/links/" + code + "/stats")
                .then()
                .statusCode(200)
                .extract()
                .jsonPath();
    }

    @Test
    void daysAreUtcDatesAscendingWithDistinctVisitorsPerDay() {
        String key = newOwnerKey();
        String code = newLink(key);
        // Seeded out of order; offsets other than UTC must be grouped by their UTC date.
        seed(code, "2026-01-03T00:30:00+02:00", null, "browser", "a"); // 2026-01-02 UTC
        seed(code, "2026-01-01T23:59:59Z", null, "bot", "a");
        seed(code, "2026-01-02T00:00:00Z", null, "browser", "a");
        seed(code, "2026-01-02T12:00:00Z", null, "other", "b");
        seed(code, "2026-01-05T08:00:00-05:00", null, "other", "c"); // 2026-01-05 UTC

        JsonPath stats = stats(key, code);

        assertThat(stats.getLong("totalClicks")).isEqualTo(5);
        assertThat(stats.<Map<String, Object>>getList("clicksByDay"))
                .containsExactly(
                        day("2026-01-01", "clicks", 1), day("2026-01-02", "clicks", 3), day("2026-01-05", "clicks", 1));
        assertThat(stats.<Map<String, Object>>getList("uniqueVisitorsByDay"))
                .containsExactly(
                        day("2026-01-01", "visitors", 1),
                        day("2026-01-02", "visitors", 2),
                        day("2026-01-05", "visitors", 1));
        assertThat(stats.getLong("userAgents.browser")).isEqualTo(2);
        assertThat(stats.getLong("userAgents.bot")).isEqualTo(1);
        assertThat(stats.getLong("userAgents.other")).isEqualTo(2);
    }

    @Test
    void topReferrersAreFiveByClicksDescendingThenHostAscending() {
        String key = newOwnerKey();
        String code = newLink(key);
        String at = "2026-02-01T10:00:00Z";
        for (int i = 0; i < 3; i++) {
            seed(code, at, "c.example", "other", "a");
        }
        for (String host : List.of("b.example", "a.example")) {
            seed(code, at, host, "other", "a");
            seed(code, at, host, "other", "a");
        }
        for (String host : List.of("g.example", "f.example", "e.example", "d.example")) {
            seed(code, at, host, "other", "a");
        }
        seed(code, at, null, "other", "a");

        JsonPath stats = stats(key, code);

        assertThat(stats.getLong("totalClicks")).isEqualTo(12);
        assertThat(stats.<String>getList("topReferrers.host"))
                .containsExactly("c.example", "a.example", "b.example", "d.example", "e.example");
        assertThat(stats.<Integer>getList("topReferrers.clicks")).containsExactly(3, 2, 2, 1, 1);
    }

    @Test
    void otherLinksClicksAreNotCounted() {
        String key = newOwnerKey();
        String mine = newLink(key);
        String other = newLink(key);
        seed(other, "2026-03-01T10:00:00Z", "x.example", "bot", "a");

        JsonPath stats = stats(key, mine);

        assertThat(stats.getLong("totalClicks")).isZero();
        assertThat(stats.getList("topReferrers")).isEmpty();
    }

    private static Map<String, Object> day(String date, String field, int count) {
        return Map.of("date", date, field, count);
    }
}
