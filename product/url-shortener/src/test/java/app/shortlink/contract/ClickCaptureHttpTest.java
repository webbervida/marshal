package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.restassured.path.json.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AC-6 click capture: REQ-028..REQ-030 (REQ-031 is in {@link ClickPrivacyHttpTest}).
 *
 * <p>Not observable over HTTP in this contract (left to unit / integration tests):
 *
 * <ul>
 *   <li>REQ-028: the redirect still answers 302 when click persistence fails or the queue is full; "never slows".
 *   <li>REQ-029: queue bound, non-blocking enqueue, the counter going up by the number of dropped clicks,
 *       batched writes. Only the metric being registered is checked here.
 *   <li>REQ-030: visitor hash = SHA-256(ip + daily salt) and the salt changing per day. Only the referrer host and
 *       the user-agent class are checked, through stats.
 * </ul>
 */
class ClickCaptureHttpTest extends ContractTestBase {

    static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    static final String BOT_UA = "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)";
    static final String OTHER_UA = "Zzyzx/1.0";

    @Test
    void req028_redirectRecordsAClick() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/click");

        follow(code).then().statusCode(302);

        awaitTotalClicks(key, code, 1);
    }

    @Test
    void req029_droppedClicksMetricIsRegistered() {
        given().when()
                .get("/actuator/metrics/shortlink.clicks.dropped")
                .then()
                .statusCode(200)
                .body("name", equalTo("shortlink.clicks.dropped"));
    }

    @Test
    void req030_onlyTheReferrerHostIsKept() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/referrer");

        follow(code, "https://news.example.com/a?b=c", BROWSER_UA).then().statusCode(302);

        JsonPath stats = awaitTotalClicks(key, code, 1);
        List<String> hosts = stats.getList("topReferrers.host");
        assertEquals(List.of("news.example.com"), hosts);
        for (String host : hosts) {
            assertFalse(host.contains("?"));
            assertFalse(host.contains("/"));
        }
    }

    @Test
    void req030_userAgentIsClassifiedAsBrowserBotOrOther() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/agents");

        follow(code, null, BROWSER_UA).then().statusCode(302);
        follow(code, null, BOT_UA).then().statusCode(302);
        follow(code, null, OTHER_UA).then().statusCode(302);
        follow(code, null, "").then().statusCode(302);

        JsonPath stats = awaitTotalClicks(key, code, 4);
        assertEquals(1L, asLong(stats.get("userAgents.browser")), "browser");
        assertEquals(1L, asLong(stats.get("userAgents.bot")), "bot");
        assertEquals(2L, asLong(stats.get("userAgents.other")), "other (unknown and empty user agent)");
    }
}
