package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

/**
 * AC-9 rate limit: REQ-038..REQ-039 (default 60 creations per minute per owner).
 *
 * <p>Not observable over HTTP in this contract: REQ-039 sharing across instances through Postgres (needs two app
 * instances on one database). Checked here: the limit holds for an owner across consecutive requests and keeps
 * refusing once exhausted.
 */
class RateLimitHttpTest extends ContractTestBase {

    private static final int LIMIT = 60;

    @Test
    void req038_creationBeyondTheLimitIs429WithRetryAfter() {
        String key = newOwnerKey();
        exhaust(key);

        Response r = create(key, json("url", "https://example.com/rl/over"));

        assertProblem(r, 429);
        assertRetryAfter(r);
    }

    @Test
    void req038_replaysAndRejectedBodiesCountTowardTheLimit() {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();
        String replayBody = json("url", "https://example.com/rl/replay");

        createIdempotent(key, idem, replayBody).then().statusCode(201);
        for (int i = 0; i < 19; i++) {
            createIdempotent(key, idem, replayBody).then().statusCode(200);
        }
        for (int i = 0; i < 20; i++) {
            create(key, json("url", "https://example.com/rl/mix/" + i)).then().statusCode(201);
        }
        for (int i = 0; i < 20; i++) {
            create(key, "{}").then().statusCode(400);
        }

        Response r = create(key, json("url", "https://example.com/rl/mix/over"));
        assertProblem(r, 429);
        assertRetryAfter(r);
    }

    @Test
    void req038_unauthenticatedRequestsDoNotCount() {
        String key = newOwnerKey();
        for (int i = 0; i < 10; i++) {
            given().contentType("application/json")
                    .body(json("url", "https://example.com/rl/anon"))
                    .when()
                    .post("/api/v1/links")
                    .then()
                    .statusCode(401);
            create("wrong-" + RUN, json("url", "https://example.com/rl/wrong"))
                    .then()
                    .statusCode(401);
        }

        exhaust(key);

        assertProblem(create(key, json("url", "https://example.com/rl/anon-over")), 429);
    }

    @Test
    void req038_otherOwnersAreNotAffected() {
        String limited = newOwnerKey();
        String other = newOwnerKey();
        exhaust(limited);
        assertProblem(create(limited, json("url", "https://example.com/rl/limited")), 429);

        create(other, json("url", "https://example.com/rl/other")).then().statusCode(201);
    }

    @Test
    void req039_exhaustedLimitKeepsRefusingCreations() {
        String key = newOwnerKey();
        exhaust(key);

        for (int i = 0; i < 3; i++) {
            Response r = create(key, json("url", "https://example.com/rl/again/" + i));
            assertProblem(r, 429);
            assertRetryAfter(r);
        }
    }

    /** Uses up the owner's 60 creations (each must succeed with 201). */
    private static void exhaust(String key) {
        for (int i = 0; i < LIMIT; i++) {
            create(key, json("url", "https://example.com/rl/" + i)).then().statusCode(201);
        }
    }

    private static void assertRetryAfter(Response r) {
        String retryAfter = r.header("Retry-After");
        assertNotNull(retryAfter, "Retry-After header");
        assertTrue(retryAfter.matches("^\\d+$"), () -> "Retry-After must be whole seconds: " + retryAfter);
        int seconds = Integer.parseInt(retryAfter);
        assertTrue(seconds >= 1 && seconds <= 60, () -> "Retry-After out of range: " + seconds);
    }
}
