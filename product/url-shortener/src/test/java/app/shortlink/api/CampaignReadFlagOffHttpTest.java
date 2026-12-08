package app.shortlink.api;

import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * URL-303 REQ-003/REQ-009: with shortlink.features.campaigns=false a row that has a campaign (e.g. written while the
 * flag was on) is read without any campaign property.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shortlink.features.campaigns=false")
class CampaignReadFlagOffHttpTest extends HttpTestBase {

    @Autowired
    JdbcClient jdbc;

    @Test
    void taggedRowHasNoCampaignPropertyOnReadsWhenTheFlagIsOff() {
        String key = newOwnerKey();
        String code = post(key, "{\"url\":\"https://example.com/tagged-off\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        int updated = jdbc.sql("UPDATE link SET campaign = :campaign WHERE code = :code")
                .param("campaign", "Spring" + RUN)
                .param("code", code)
                .update();
        assertEquals(1, updated);

        Map<String, Object> got = get(key, "/api/v1/links/" + code)
                .then()
                .statusCode(200)
                .body("$", not(hasKey("campaign")))
                .extract()
                .jsonPath()
                .getMap("$");
        assertEquals(Set.of("code", "url", "expiresAt", "disabled"), got.keySet());

        List<Map<String, Object>> links = get(key, "/api/v1/links")
                .then()
                .statusCode(200)
                .extract()
                .jsonPath()
                .getList("links");
        assertEquals(1, links.size(), () -> "links: " + links);
        assertEquals(
                Set.of("code", "url", "expiresAt", "disabled"), links.get(0).keySet());
    }
}
