package app.shortlink.review;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ExpiresAtPrecisionReviewTest extends HttpTestBase {

    private static Response send(String apiKey, String idempotencyKey, String body) {
        return given().header("X-Api-Key", apiKey)
                .header("Idempotency-Key", idempotencyKey)
                .contentType("application/json")
                .body(body)
                .when()
                .post("/api/v1/links");
    }

    /** REQ-004: a replay returns the same link, so it must show the same expiresAt as the original 201. */
    @Test
    void replayShowsTheSameExpiresAtAsTheCreate() {
        String owner = newOwnerKey();
        String idem = UUID.randomUUID().toString();
        String body = "{\"url\":\"https://example.com/p\",\"expiresAt\":\"2099-01-01T00:00:00.123456789Z\"}";

        Response first = send(owner, idem, body);
        first.then().statusCode(201);
        Response replay = send(owner, idem, body);
        replay.then().statusCode(200);

        assertEquals(first.jsonPath().getString("expiresAt"), replay.jsonPath().getString("expiresAt"));
    }
}
