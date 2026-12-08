package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** URL-303 REQ-004/REQ-005: GET /api/v1/campaigns/{campaign}/stats with the flag on, over real HTTP and Postgres. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shortlink.features.campaigns=true")
class CampaignStatsHttpTest extends HttpTestBase {

    private static final AtomicInteger NEXT = new AtomicInteger();
    private static final long VISIBILITY_NANOS = 5_000_000_000L;

    private static String unique(String prefix) {
        return prefix + RUN + "_" + NEXT.incrementAndGet();
    }

    private static String create(String key, String json) {
        return post(key, json).then().statusCode(201).extract().path("code");
    }

    private static String tagged(String key, String alias, String campaign) {
        String json = "{\"url\":\"https://example.com/" + alias + "\",\"alias\":\"" + alias + "\",\"campaign\":\""
                + campaign + "\"}";
        return create(key, json);
    }

    private static Response stats(String key, String campaign) {
        return get(key, "/api/v1/campaigns/" + campaign + "/stats");
    }

    /** n redirects of the code, then waits until its per-link stats show them. */
    private static void click(String key, String code, int n) throws InterruptedException {
        for (int i = 0; i < n; i++) {
            given().redirects().follow(false).when().get("/" + code).then().statusCode(302);
        }
        long deadline = System.nanoTime() + VISIBILITY_NANOS;
        while (true) {
            long total = ((Number) get(key, "/api/v1/links/" + code + "/stats")
                            .then()
                            .statusCode(200)
                            .extract()
                            .path("totalClicks"))
                    .longValue();
            if (total >= n || System.nanoTime() > deadline) {
                assertEquals(n, total, "clicks of " + code + " visible within 5 s");
                return;
            }
            Thread.sleep(100);
        }
    }

    private static long asLong(Object o) {
        return ((Number) o).longValue();
    }

    @Test
    void aggregatesTheOwnersTaggedLinksSortedByCode() throws InterruptedException {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String campaign = unique("cs");
        String prefix = unique("L");
        // created in reverse order, so the sorting comes from the query
        String second = tagged(owner, prefix + "b", campaign);
        String first = tagged(owner, prefix + "A", campaign);
        String untagged = create(owner, "{\"url\":\"https://example.com/untagged\"}");
        String otherCampaign = tagged(owner, unique("oc"), unique("cso"));
        String otherOwner = tagged(other, unique("oo"), campaign);

        click(owner, first, 3);
        click(owner, second, 2);
        click(owner, untagged, 1);
        click(owner, otherCampaign, 1);
        click(other, otherOwner, 4);

        Response r = stats(owner, campaign);
        r.then().statusCode(200).contentType(startsWith("application/json"));
        JsonPath jp = r.jsonPath();
        assertEquals(campaign, jp.getString("campaign"));
        assertEquals(5L, asLong(jp.get("totalClicks")));
        assertEquals(List.of(first, second), jp.getList("links.code"));
        assertEquals(3L, asLong(jp.get("links[0].totalClicks")));
        assertEquals(2L, asLong(jp.get("links[1].totalClicks")));

        List<Map<String, Object>> days = jp.getList("clicksByDay");
        long sum = 0;
        for (Map<String, Object> day : days) {
            assertEquals(Set.of("date", "clicks"), day.keySet());
            assertEquals(true, ((String) day.get("date")).matches("^\\d{4}-\\d{2}-\\d{2}$"), () -> "day " + day);
            sum += asLong(day.get("clicks"));
        }
        assertEquals(5L, sum);
    }

    @Test
    void campaignMatchIsCaseSensitive() throws InterruptedException {
        String owner = newOwnerKey();
        String base = unique("pring");
        String upper = tagged(owner, unique("up"), "S" + base);
        String lower = tagged(owner, unique("lo"), "s" + base);
        click(owner, upper, 1);
        click(owner, lower, 2);

        JsonPath jp = stats(owner, "S" + base).then().statusCode(200).extract().jsonPath();
        assertEquals(List.of(upper), jp.getList("links.code"));
        assertEquals(1L, asLong(jp.get("totalClicks")));

        JsonPath low = stats(owner, "s" + base).then().statusCode(200).extract().jsonPath();
        assertEquals(List.of(lower), low.getList("links.code"));
        assertEquals(2L, asLong(low.get("totalClicks")));
    }

    @Test
    void unusedCampaignIs200WithZerosAndEmptyLists() {
        String owner = newOwnerKey();
        String campaign = unique("none");
        stats(owner, campaign)
                .then()
                .statusCode(200)
                .body("campaign", equalTo(campaign))
                .body("totalClicks", equalTo(0))
                .body("clicksByDay", equalTo(List.of()))
                .body("links", equalTo(List.of()));
    }

    @Test
    void campaignUsedOnlyByAnotherOwnerIs200Empty() throws InterruptedException {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String campaign = unique("theirs");
        String code = tagged(other, unique("th"), campaign);
        click(other, code, 1);

        stats(owner, campaign)
                .then()
                .statusCode(200)
                .body("totalClicks", equalTo(0))
                .body("clicksByDay", equalTo(List.of()))
                .body("links", equalTo(List.of()));
    }

    @Test
    void linkWithoutClicksIsListedWithZero() {
        String owner = newOwnerKey();
        String campaign = unique("zero");
        String code = tagged(owner, unique("z"), campaign);

        stats(owner, campaign)
                .then()
                .statusCode(200)
                .body("totalClicks", equalTo(0))
                .body("clicksByDay", equalTo(List.of()))
                .body("links.code", equalTo(List.of(code)))
                .body("links[0].totalClicks", equalTo(0));
    }

    @Test
    void withoutOrWithAnUnknownKeyIs401Problem() {
        String campaign = unique("auth");
        given().when()
                .get("/api/v1/campaigns/" + campaign + "/stats")
                .then()
                .statusCode(401)
                .contentType(startsWith("application/problem+json"));
        stats("unknown-" + RUN + "-key", campaign)
                .then()
                .statusCode(401)
                .contentType(startsWith("application/problem+json"));
    }

    @Test
    void malformedCampaignIs400InvalidRequest() {
        String owner = newOwnerKey();
        for (String bad : List.of("x".repeat(65), "a.b")) {
            stats(owner, bad)
                    .then()
                    .statusCode(400)
                    .contentType(startsWith("application/problem+json"))
                    .body("type", equalTo("urn:shortlink:problem:invalid-request"));
        }
        stats(owner, "x".repeat(64)).then().statusCode(200);
    }
}
