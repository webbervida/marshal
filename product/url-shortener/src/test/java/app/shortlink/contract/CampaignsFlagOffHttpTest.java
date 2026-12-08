package app.shortlink.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * URL-303 with shortlink.features.campaigns=false: REQ-007, REQ-008, REQ-009 and REQ-010 (flag-off parts).
 *
 * <p>Not observable over HTTP here, left to other gates: REQ-009 "api/openapi.yaml diff only adds" and "existing
 * test suite passes"; REQ-010 "StatsConsumerContractTest passes" and "no file under
 * src/test/java/app/shortlink/consumer/** is modified". The req009/req010 tests below are regression guards for the
 * existing payloads (they also hold on the base).
 */
@TestPropertySource(properties = "shortlink.features.campaigns=false")
class CampaignsFlagOffHttpTest extends CampaignContractSupport {

    @Test
    void req007_flagOffCreateWithCampaignIs400AndCreatesNothing() {
        String key = newOwnerKey();
        String alias = uniqueAlias("off");

        assertProblem(create(key, json("url", "https://example.com/x", "alias", alias, "campaign", "x")), 400);

        assertNoLinks(key);
        getLink(key, alias).then().statusCode(404);
    }

    @Test
    void req007_flagOffCreateWithoutCampaignStill201() {
        String key = newOwnerKey();
        Response r = create(key, json("url", "https://example.com/plain"));
        r.then().statusCode(201);
        assertFalse(root(r).containsKey("campaign"));
        // the flag is off on this context
        assertProblem(create(key, json("url", "https://example.com/x", "campaign", "x")), 400);
    }

    @Test
    void req008_flagOffCampaignStatsIs404Problem() {
        String key = newOwnerKey();
        assertProblem(campaignStats(key, uniqueCampaign()), 404);
    }

    @Test
    void req008_flagOffCampaignStatsStillRequiresKey() {
        String key = newOwnerKey();
        assertProblem(campaignStatsWithoutKey(uniqueCampaign()), 401);
        assertProblem(campaignStats(key, uniqueCampaign()), 404);
    }

    @Test
    void req009_flagOffExistingPayloadsHaveNoCampaignField() {
        String key = newOwnerKey();
        Response created = create(key, json("url", "https://example.com/existing"));
        created.then().statusCode(201);
        assertEquals(Set.of("code", "url", "expiresAt"), root(created).keySet());
        String code = created.path("code");

        Response get = getLink(key, code);
        get.then().statusCode(200);
        assertEquals(Set.of("code", "url", "expiresAt", "disabled"), root(get).keySet());

        Map<String, Object> item = listItem(key, code);
        assertEquals(Set.of("code", "url", "expiresAt", "disabled"), item.keySet());

        Response stats = stats(key, code);
        stats.then().statusCode(200);
        assertEquals(
                Set.of("code", "totalClicks", "clicksByDay", "topReferrers", "userAgents", "uniqueVisitorsByDay"),
                root(stats).keySet());
    }

    @Test
    void req009_flagOffExistingErrorShapesUnchanged() {
        String key = newOwnerKey();
        assertProblem(create(key, json("url", "not a url")), 400);
        assertProblem(getLink(key, unknownCode()), 404);
        assertProblem(listLinks("unknown-" + RUN + "-key"), 401);
    }

    @Test
    void req010_flagOffStatsKeepConsumerFields() {
        String key = newOwnerKey();
        String code = createLink(key, "https://dashboards.example.com/x");

        Map<String, Object> body =
                root(stats(key, code).then().statusCode(200).extract().response());
        for (String field :
                List.of("code", "totalClicks", "clicksByDay", "topReferrers", "userAgents", "uniqueVisitorsByDay")) {
            assertTrue(body.containsKey(field) && body.get(field) != null, () -> "missing " + field + " in " + body);
        }
    }
}
