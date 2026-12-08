package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import app.shortlink.ShortlinkApplication;
import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * REQ-039: two application instances on the same database share one per-owner limit. A second instance of the app is
 * started next to the test's own, and one owner's creations are spread over both.
 */
class RateLimitAcrossInstancesHttpTest extends HttpTestBase {

    private static final int LIMIT = 60;

    private static Response create(int port, String key, String url) {
        return given().port(port)
                .header("X-Api-Key", key)
                .contentType("application/json")
                .body("{\"url\":\"" + url + "\"}")
                .when()
                .post("/api/v1/links");
    }

    @Test
    void combinedCreationsOnTwoInstancesBeyondTheLimitAre429() {
        int owner = newOwner();
        String key = apiKey(owner);
        try (ConfigurableApplicationContext second = new SpringApplicationBuilder(ShortlinkApplication.class)
                .properties("server.port=0", "shortlink.security.bootstrap-keys=" + ownerName(owner) + ":" + key)
                .run()) {
            Integer secondPort = second.getEnvironment().getProperty("local.server.port", Integer.class);
            assertNotNull(secondPort, "second instance port");

            for (int i = 0; i < LIMIT; i++) {
                int target = i % 2 == 0 ? port : secondPort;
                create(target, key, "https://example.com/shared/" + i).then().statusCode(201);
            }

            for (int target : new int[] {port, secondPort}) {
                create(target, key, "https://example.com/shared/over")
                        .then()
                        .statusCode(429)
                        .contentType(startsWith("application/problem+json"))
                        .header("Retry-After", matchesPattern("^[1-9]\\d*$"))
                        .body("status", equalTo(429))
                        .body("type", equalTo("urn:shortlink:problem:rate-limited"));
            }
        }
    }
}
