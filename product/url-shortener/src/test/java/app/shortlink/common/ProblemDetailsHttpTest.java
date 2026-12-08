package app.shortlink.common;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.shortlink.support.HttpTestBase;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * REQ-021: every error, including those produced by the framework or the security chain, is application/problem+json
 * with a urn:shortlink:problem type, a title and status equal to the HTTP status.
 */
class ProblemDetailsHttpTest extends HttpTestBase {

    private static void assertProblem(Response r, int status, String slug) {
        assertEquals(status, r.statusCode(), () -> "status; body was: " + r.asString());
        String contentType = r.header("Content-Type");
        assertNotNull(contentType, "Content-Type");
        assertTrue(
                contentType.toLowerCase(Locale.ROOT).startsWith("application/problem+json"),
                () -> "Content-Type was " + contentType);
        JsonPath body = new JsonPath(r.asString());
        assertEquals(Integer.valueOf(status), body.get("status"), "problem.status");
        assertNotNull(body.get("title"), "problem.title");
        assertEquals("urn:shortlink:problem:" + slug, body.get("type"), "problem.type");
    }

    private static Response follow(String code) {
        return given().redirects().follow(false).when().get("/" + code);
    }

    private static String createAlias(String key, String alias) {
        post(key, "{\"url\":\"https://example.com/pd\",\"alias\":\"" + alias + "\"}")
                .then()
                .statusCode(201);
        return alias;
    }

    @Test
    void badRequestsAreProblems() {
        String key = newOwnerKey();
        assertProblem(post(key, "{not json"), 400, "invalid-request");
        assertProblem(post(key, "[1,2]"), 400, "invalid-request");
        assertProblem(post(key, ""), 400, "invalid-request");
        assertProblem(post(key, "{}"), 400, "invalid-request");
        assertProblem(post(key, "{\"url\":\"ftp://example.com/x\"}"), 400, "invalid-request");
    }

    @Test
    void unauthorizedAndForbiddenAreProblems() {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String alias = createAlias(owner, "pd" + RUN + "a");

        assertProblem(given().when().get("/api/v1/links"), 401, "unauthorized");
        assertProblem(get("wrong-" + RUN, "/api/v1/links"), 401, "unauthorized");
        assertProblem(get(other, "/api/v1/links/" + alias), 403, "forbidden");
        // Routes that stay denied, with or without a key.
        assertProblem(given().when().get("/api/v1/anything"), 403, "forbidden");
        assertProblem(get(owner, "/api/v1/anything"), 403, "forbidden");
        assertProblem(given().when().get("/a/b"), 403, "forbidden");
        assertProblem(given().when().get("/actuator/info"), 403, "forbidden");
    }

    @Test
    void notFoundConflictAndGoneAreProblems() {
        String key = newOwnerKey();
        String alias = createAlias(key, "pd" + RUN + "b");

        assertProblem(follow("nx" + RUN + "zz"), 404, "not-found");
        assertProblem(get(key, "/api/v1/links/nx" + RUN + "zz"), 404, "not-found");
        assertProblem(get(key, "/api/v1/links/x/y/z"), 404, "not-found");
        assertProblem(
                post(key, "{\"url\":\"https://example.com/pd2\",\"alias\":\"" + alias + "\"}"), 409, "alias-taken");

        given().header("X-Api-Key", key)
                .when()
                .delete("/api/v1/links/" + alias)
                .then()
                .statusCode(204);
        assertProblem(follow(alias), 410, "link-disabled");
    }

    @Test
    void frameworkErrorsAreProblems() {
        String key = newOwnerKey();
        assertProblem(given().header("X-Api-Key", key).when().put("/api/v1/links"), 405, "method-not-allowed");
        assertProblem(
                given().header("X-Api-Key", key)
                        .contentType("text/plain")
                        .body("https://example.com")
                        .when()
                        .post("/api/v1/links"),
                415,
                "unsupported-media-type");
    }

    @Test
    void rateLimitIsAProblemWithRetryAfter() {
        String key = newOwnerKey();
        for (int i = 0; i < 60; i++) {
            post(key, "{}").then().statusCode(400);
        }
        Response r = post(key, "{}");
        assertProblem(r, 429, "rate-limited");
        assertTrue(r.header("Retry-After").matches("^[1-9]\\d*$"), "Retry-After");
    }
}
