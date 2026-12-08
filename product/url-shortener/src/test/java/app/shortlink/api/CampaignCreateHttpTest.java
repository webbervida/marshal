package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** URL-303 create with shortlink.features.campaigns=true, over real HTTP and Postgres. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shortlink.features.campaigns=true")
class CampaignCreateHttpTest extends HttpTestBase {

    private static final AtomicInteger NEXT = new AtomicInteger();

    private static String campaign() {
        return "cc" + RUN + "_" + NEXT.incrementAndGet();
    }

    private static String body(String url, String campaign) {
        return "{\"url\":\"" + url + "\",\"campaign\":\"" + campaign + "\"}";
    }

    private static Response postIdem(String apiKey, String idemKey, String json) {
        return given().header("X-Api-Key", apiKey)
                .header("Idempotency-Key", idemKey)
                .contentType("application/json")
                .body(json)
                .when()
                .post("/api/v1/links");
    }

    private static void assertInvalid(Response r) {
        r.then()
                .statusCode(400)
                .contentType(startsWith("application/problem+json"))
                .body("type", equalTo("urn:shortlink:problem:invalid-request"))
                .body("status", equalTo(400))
                .body("detail", equalTo("campaign must be 1-64 characters of [A-Za-z0-9_-]"));
    }

    private static void assertNoLinks(String apiKey) {
        get(apiKey, "/api/v1/links").then().statusCode(200).body("links.size()", equalTo(0));
    }

    @Test
    void createWithCampaignIs201WithLocationAndEchoesItExactly() {
        String key = newOwnerKey();
        String campaign = "Spring" + campaign();

        Response r = post(key, body("https://example.com/c", campaign));

        r.then()
                .statusCode(201)
                .body("campaign", equalTo(campaign))
                .body("expiresAt", nullValue())
                .body("$", hasKey("expiresAt"));
        assertEquals("/api/v1/links/" + r.path("code"), r.header("Location"));
    }

    @Test
    void oneAndSixtyFourCharacterCampaignsAreAccepted() {
        String key = newOwnerKey();
        post(key, body("https://example.com/1", "a")).then().statusCode(201).body("campaign", equalTo("a"));
        String base = campaign();
        String sixtyFour = base + "-".repeat(64 - base.length());
        post(key, body("https://example.com/64", sixtyFour))
                .then()
                .statusCode(201)
                .body("campaign", equalTo(sixtyFour));
    }

    @Test
    void withoutOrWithNullCampaignTheResponseHasNoCampaignProperty() {
        String key = newOwnerKey();
        post(key, "{\"url\":\"https://example.com/plain\"}")
                .then()
                .statusCode(201)
                .body("$", not(hasKey("campaign")));
        post(key, "{\"url\":\"https://example.com/null\",\"campaign\":null}")
                .then()
                .statusCode(201)
                .body("$", not(hasKey("campaign")));
    }

    @Test
    void invalidCampaignsAre400AndCreateNothing() {
        String key = newOwnerKey();
        String base = campaign();
        for (String bad : List.of("", "a b", "a.b", "a/b", "x".repeat(65), base + "\\n", "\\u00e9")) {
            assertInvalid(post(key, body("https://example.com/bad", bad)));
        }
        assertNoLinks(key);
    }

    @Test
    void campaignIsValidatedBeforeTheIdempotencyLookup() {
        String key = newOwnerKey();
        String idem = "cc-" + RUN + "-" + UUID.randomUUID();
        postIdem(key, idem, body("https://example.com/i", campaign())).then().statusCode(201);

        assertInvalid(postIdem(key, idem, body("https://example.com/i", "a.b")));
    }

    @Test
    void idempotentReplayKeepsTheCampaignAndADifferentCampaignIsConflict() {
        String key = newOwnerKey();
        String idem = "cc-" + RUN + "-" + UUID.randomUUID();
        String campaign = campaign();

        String code = postIdem(key, idem, body("https://example.com/r", campaign))
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        postIdem(key, idem, body("https://example.com/r", campaign))
                .then()
                .statusCode(200)
                .body("code", equalTo(code))
                .body("campaign", equalTo(campaign));
        postIdem(key, idem, body("https://example.com/r", campaign + "x"))
                .then()
                .statusCode(409)
                .body("type", equalTo("urn:shortlink:problem:idempotency-conflict"));
        postIdem(key, idem, "{\"url\":\"https://example.com/r\"}")
                .then()
                .statusCode(409)
                .body("type", equalTo("urn:shortlink:problem:idempotency-conflict"));
    }

    @Test
    void untaggedIdempotentReplayStillMatches() {
        String key = newOwnerKey();
        String idem = "cc-" + RUN + "-" + UUID.randomUUID();
        String json = "{\"url\":\"https://example.com/u\"}";
        String code = postIdem(key, idem, json).then().statusCode(201).extract().path("code");

        postIdem(key, idem, json)
                .then()
                .statusCode(200)
                .body("code", equalTo(code))
                .body("$", not(hasKey("campaign")));
        postIdem(key, idem, body("https://example.com/u", campaign())).then().statusCode(409);
    }
}
