package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** URL-303 REQ-003: the campaign on reads with shortlink.features.campaigns=true, over real HTTP and Postgres. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shortlink.features.campaigns=true")
class CampaignReadHttpTest extends HttpTestBase {

    private static final AtomicInteger NEXT = new AtomicInteger();

    private static String campaign() {
        return "cr" + RUN + "_" + NEXT.incrementAndGet();
    }

    private static String body(String url, String campaign) {
        return "{\"url\":\"" + url + "\",\"campaign\":\"" + campaign + "\"}";
    }

    private static String create(String key, String json) {
        return post(key, json).then().statusCode(201).extract().path("code");
    }

    private static Map<String, Object> item(String key, String code) {
        List<Map<String, Object>> links = get(key, "/api/v1/links")
                .then()
                .statusCode(200)
                .extract()
                .jsonPath()
                .getList("links");
        return links.stream()
                .filter(l -> code.equals(l.get("code")))
                .findFirst()
                .orElseThrow(() -> new AssertionError(code + " not in " + links));
    }

    @Test
    void getAndListReturnTheCampaign() {
        String key = newOwnerKey();
        String campaign = campaign();
        String code = create(key, body("https://example.com/r", campaign));

        get(key, "/api/v1/links/" + code)
                .then()
                .statusCode(200)
                .body("code", equalTo(code))
                .body("campaign", equalTo(campaign))
                .body("disabled", equalTo(false));
        assertEquals(campaign, item(key, code).get("campaign"));
    }

    @Test
    void untaggedLinkOmitsTheCampaignPropertyOnReads() {
        String key = newOwnerKey();
        String plain = create(key, "{\"url\":\"https://example.com/plain\"}");
        String nulled = create(key, "{\"url\":\"https://example.com/null\",\"campaign\":null}");

        for (String code : List.of(plain, nulled)) {
            Map<String, Object> got = get(key, "/api/v1/links/" + code)
                    .then()
                    .statusCode(200)
                    .body("$", not(hasKey("campaign")))
                    .extract()
                    .jsonPath()
                    .getMap("$");
            assertEquals(Set.of("code", "url", "expiresAt", "disabled"), got.keySet());
            assertEquals(
                    Set.of("code", "url", "expiresAt", "disabled"),
                    item(key, code).keySet());
        }
    }

    @Test
    void campaignCaseIsPreservedOnReads() {
        String key = newOwnerKey();
        String upper = "Spring" + campaign();
        String lower = "spring" + upper.substring("Spring".length());
        String codeUpper = create(key, body("https://example.com/u", upper));
        String codeLower = create(key, body("https://example.com/l", lower));

        get(key, "/api/v1/links/" + codeUpper).then().statusCode(200).body("campaign", equalTo(upper));
        get(key, "/api/v1/links/" + codeLower).then().statusCode(200).body("campaign", equalTo(lower));
        assertEquals(upper, item(key, codeUpper).get("campaign"));
        assertEquals(lower, item(key, codeLower).get("campaign"));
    }

    @Test
    void disabledTaggedLinkKeepsItsCampaignOnReads() {
        String key = newOwnerKey();
        String campaign = campaign();
        String code = create(key, body("https://example.com/d", campaign));
        given().header("X-Api-Key", key)
                .when()
                .delete("/api/v1/links/" + code)
                .then()
                .statusCode(204);

        get(key, "/api/v1/links/" + code)
                .then()
                .statusCode(200)
                .body("disabled", equalTo(true))
                .body("campaign", equalTo(campaign));
    }

    @Test
    void idempotentReplayReturnsTheStoredCampaign() {
        String key = newOwnerKey();
        String campaign = "Mixed" + campaign();
        String idem = "cr-" + RUN + "-" + UUID.randomUUID();
        String json = body("https://example.com/i", campaign);

        Response first = given().header("X-Api-Key", key)
                .header("Idempotency-Key", idem)
                .contentType("application/json")
                .body(json)
                .when()
                .post("/api/v1/links");
        first.then().statusCode(201).body("campaign", equalTo(campaign));
        String code = first.path("code");

        given().header("X-Api-Key", key)
                .header("Idempotency-Key", idem)
                .contentType("application/json")
                .body(json)
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(200)
                .body("code", equalTo(code))
                .body("campaign", equalTo(campaign));
        get(key, "/api/v1/links/" + code).then().statusCode(200).body("campaign", equalTo(campaign));
    }
}
