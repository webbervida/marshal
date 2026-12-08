package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** URL-303 create with shortlink.features.campaigns=false, over real HTTP and Postgres. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shortlink.features.campaigns=false")
class CampaignFlagOffHttpTest extends HttpTestBase {

    @Test
    void createWithAnyCampaignIs400AndCreatesNothing() {
        String key = newOwnerKey();
        String alias = "Off" + RUN;
        for (String campaign : List.of("x", "spring_sale-2027", "", "a.b")) {
            post(
                            key,
                            "{\"url\":\"https://example.com/x\",\"alias\":\"" + alias + "\",\"campaign\":\"" + campaign
                                    + "\"}")
                    .then()
                    .statusCode(400)
                    .contentType(startsWith("application/problem+json"))
                    .body("type", equalTo("urn:shortlink:problem:invalid-request"))
                    .body("status", equalTo(400))
                    .body("detail", equalTo("campaign is not enabled"));
        }
        get(key, "/api/v1/links").then().statusCode(200).body("links.size()", equalTo(0));
        get(key, "/api/v1/links/" + alias).then().statusCode(404);
    }

    @Test
    void createWithoutCampaignIs201WithTheExistingShape() {
        String key = newOwnerKey();
        Map<String, Object> body = post(key, "{\"url\":\"https://example.com/plain\"}")
                .then()
                .statusCode(201)
                .extract()
                .jsonPath()
                .getMap("$");
        assertEquals(Set.of("code", "url", "expiresAt"), body.keySet());
    }

    @Test
    void campaignStatsWithAValidKeyIs404NotFoundProblem() {
        String key = newOwnerKey();
        for (String campaign : List.of("Off" + RUN, "a.b")) {
            get(key, "/api/v1/campaigns/" + campaign + "/stats")
                    .then()
                    .statusCode(404)
                    .contentType(startsWith("application/problem+json"))
                    .body("type", equalTo("urn:shortlink:problem:not-found"))
                    .body("status", equalTo(404));
        }
    }

    @Test
    void campaignStatsWithoutAKeyIs401() {
        given().when()
                .get("/api/v1/campaigns/Off" + RUN + "/stats")
                .then()
                .statusCode(401)
                .contentType(startsWith("application/problem+json"));
    }

    @Test
    void explicitNullCampaignIsNoCampaign() {
        String key = newOwnerKey();
        post(key, "{\"url\":\"https://example.com/null\",\"campaign\":null}")
                .then()
                .statusCode(201)
                .body("$", not(hasKey("campaign")));
    }
}
