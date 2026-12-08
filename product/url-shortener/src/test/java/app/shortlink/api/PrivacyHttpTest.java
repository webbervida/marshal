package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import app.shortlink.support.HttpTestBase;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

/** REQ-031: no raw IP or query string in the click schema, the stored rows, or the logs. */
@ExtendWith(OutputCaptureExtension.class)
class PrivacyHttpTest extends HttpTestBase {

    @Autowired
    JdbcClient jdbc;

    @Test
    void clickTableHasOnlyPrivacyReducedColumns() {
        List<String> columns = jdbc.sql("""
                        SELECT column_name FROM information_schema.columns
                        WHERE table_schema = current_schema() AND table_name = 'click'
                        """).query(String.class).list();

        assertThat(columns)
                .containsExactlyInAnyOrder("id", "code", "clicked_at", "referrer_host", "ua_class", "visitor_hash");
        for (String column : columns) {
            assertThat(column.toLowerCase(Locale.ROOT)).doesNotContain("ip", "addr", "query", "url");
        }
    }

    @Test
    void storedClickAndLogsHoldNeitherIpNorQueryStrings(CapturedOutput output) throws InterruptedException {
        String key = newOwnerKey();
        String code = post(key, "{\"url\":\"https://example.org/private\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        String refererMarker = "refmark" + RUN;
        String requestMarker = "reqmark" + RUN;
        int logStart = output.getAll().length();

        given().redirects()
                .follow(false)
                .header("Referer", "https://News.Example.com/p?token=" + refererMarker)
                .header("User-Agent", "Zzyzx/1.0")
                .get("/" + code + "?utm_source=" + requestMarker)
                .then()
                .statusCode(302);

        List<String> rows = awaitRows(code);
        assertThat(rows).hasSize(1);
        String row = rows.get(0);
        assertThat(row).contains("news.example.com").doesNotContain(refererMarker, requestMarker, "?");
        assertThat(row).doesNotContain("127.0.0.1", "0:0:0:0:0:0:0:1", "::1");

        String logs = output.getAll().substring(logStart);
        assertThat(logs)
                .doesNotContain(refererMarker, requestMarker, "127.0.0.1", "0:0:0:0:0:0:0:1", "example.org/private");
    }

    /** Each stored row of the code as text, polled until at least one appears (at most 5 s). */
    private List<String> awaitRows(String code) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        List<String> rows;
        do {
            rows = jdbc.sql("SELECT c::text FROM click c WHERE code = :code")
                    .param("code", code)
                    .query(String.class)
                    .list();
            if (!rows.isEmpty()) {
                return rows;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        return rows;
    }
}
