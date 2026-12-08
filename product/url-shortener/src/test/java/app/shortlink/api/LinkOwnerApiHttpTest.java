package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import app.shortlink.support.HttpTestBase;
import org.junit.jupiter.api.Test;

class LinkOwnerApiHttpTest extends HttpTestBase {

    private static String create(String key, String url) {
        return post(key, "{\"url\":\"" + url + "\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
    }

    @Test
    void listShowsOnlyOwnLinksInCreationOrder() {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String first = create(owner, "https://example.org/1");
        String second = create(owner, "https://example.org/2");
        create(other, "https://example.org/3");

        get(owner, "/api/v1/links")
                .then()
                .statusCode(200)
                .body("links.code", contains(first, second))
                .body("links.disabled", contains(false, false));
    }

    @Test
    void getDisableGetLifecycle() {
        String key = newOwnerKey();
        String code = create(key, "https://example.org/life");

        get(key, "/api/v1/links/" + code)
                .then()
                .statusCode(200)
                .body("code", equalTo(code))
                .body("url", equalTo("https://example.org/life"))
                .body("disabled", equalTo(false));

        given().header("X-Api-Key", key)
                .when()
                .delete("/api/v1/links/" + code)
                .then()
                .statusCode(204);
        // idempotent
        given().header("X-Api-Key", key)
                .when()
                .delete("/api/v1/links/" + code)
                .then()
                .statusCode(204);

        get(key, "/api/v1/links/" + code).then().statusCode(200).body("disabled", equalTo(true));
        get(key, "/api/v1/links").then().statusCode(200).body("links.disabled", contains(true));
    }

    @Test
    void otherOwnerGets403AndCannotDisable() {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String code = create(owner, "https://example.org/mine");

        get(other, "/api/v1/links/" + code).then().statusCode(403).contentType(startsWith("application/problem+json"));
        given().header("X-Api-Key", other)
                .when()
                .delete("/api/v1/links/" + code)
                .then()
                .statusCode(403);

        get(owner, "/api/v1/links/" + code).then().statusCode(200).body("disabled", equalTo(false));
    }

    @Test
    void unknownCodeIs404WithKeyAnd401Without() {
        String key = newOwnerKey();
        String code = "unknown" + RUN;

        get(key, "/api/v1/links/" + code).then().statusCode(404).contentType(startsWith("application/problem+json"));
        given().header("X-Api-Key", key)
                .when()
                .delete("/api/v1/links/" + code)
                .then()
                .statusCode(404);
        given().when().get("/api/v1/links/" + code).then().statusCode(401);
        given().header("X-Api-Key", "wrong").when().get("/api/v1/links").then().statusCode(401);
    }

    @Test
    void healthProbesArePublic() {
        given().when().get("/actuator/health/liveness").then().statusCode(200).body("status", equalTo("UP"));
        given().when().get("/actuator/health/readiness").then().statusCode(200).body("status", equalTo("UP"));
    }
}
