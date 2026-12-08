package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Shared helpers for the URL-303 campaign contract (black-box only). Campaign names are built from the run-unique
 * alias generator, so they are unique per test and per run; they only use [A-Za-z0-9_-].
 */
abstract class CampaignContractSupport extends ContractTestBase {

    private static final Duration CLICK_VISIBILITY = Duration.ofSeconds(5);

    /** A run-unique campaign name ([A-Za-z0-9_-], at most 32 characters). */
    static String uniqueCampaign() {
        return uniqueAlias("cmp");
    }

    static Response campaignStats(String apiKey, String campaign) {
        return given().header("X-Api-Key", apiKey).when().get("/api/v1/campaigns/" + campaign + "/stats");
    }

    static Response campaignStatsWithoutKey(String campaign) {
        return given().when().get("/api/v1/campaigns/" + campaign + "/stats");
    }

    /** Creates a link with a generated code in the given campaign; asserts 201 and the echoed campaign. */
    static String createInCampaign(String apiKey, String url, String campaign) {
        Response r = create(apiKey, json("url", url, "campaign", campaign));
        assertEquals(201, r.statusCode(), () -> "create with campaign; body was: " + r.asString());
        assertEquals(campaign, r.path("campaign"), "campaign echoed on create");
        String code = r.path("code");
        assertNotNull(code);
        return code;
    }

    /** Creates a link with the given alias in the given campaign; asserts 201 and the echoed campaign. */
    static String createAliasInCampaign(String apiKey, String alias, String url, String campaign) {
        Response r = create(apiKey, json("url", url, "alias", alias, "campaign", campaign));
        assertEquals(201, r.statusCode(), () -> "create with campaign; body was: " + r.asString());
        assertEquals(alias, r.path("code"));
        assertEquals(campaign, r.path("campaign"), "campaign echoed on create");
        return alias;
    }

    /** Follows the redirect n times (each a recorded click) and waits until the link's stats show them. */
    static void click(String apiKey, String code, int n) throws InterruptedException {
        for (int i = 0; i < n; i++) {
            follow(code).then().statusCode(302);
        }
        awaitTotalClicks(apiKey, code, n);
    }

    /** Polls campaign stats until totalClicks reaches the expected value (at most 5 s); returns the last response. */
    static Response awaitCampaignTotal(String apiKey, String campaign, long expected) throws InterruptedException {
        long deadline = System.nanoTime() + CLICK_VISIBILITY.toNanos();
        Response last;
        while (true) {
            last = campaignStats(apiKey, campaign);
            if (last.statusCode() != 200) {
                break;
            }
            Object total = last.jsonPath().get("totalClicks");
            if (total instanceof Number n && n.longValue() >= expected) {
                break;
            }
            if (System.nanoTime() > deadline) {
                break;
            }
            Thread.sleep(100);
        }
        Response r = last;
        assertEquals(200, r.statusCode(), () -> "campaign stats status; body was: " + r.asString());
        assertEquals(expected, asLong(r.jsonPath().get("totalClicks")), "campaign totalClicks within 5 s");
        return r;
    }

    /** The list item for the given code in GET /api/v1/links, or fails. */
    static Map<String, Object> listItem(String apiKey, String code) {
        List<Map<String, Object>> items = links(listLinks(apiKey));
        for (Map<String, Object> item : items) {
            if (code.equals(item.get("code"))) {
                return item;
            }
        }
        throw new AssertionError("code " + code + " not in list " + items);
    }
}
