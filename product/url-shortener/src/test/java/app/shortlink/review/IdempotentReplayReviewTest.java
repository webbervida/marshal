package app.shortlink.review;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdempotentReplayReviewTest extends HttpTestBase {

    private static Response send(String apiKey, String idempotencyKey, String body) {
        return given().header("X-Api-Key", apiKey)
                .header("Idempotency-Key", idempotencyKey)
                .contentType("application/json")
                .body(body)
                .when()
                .post("/api/v1/links");
    }

    /** REQ-004: same key and same body returns 200 with the same link, also after the link has expired. */
    @Test
    void replayAfterExpiryStillReturnsTheLink() throws InterruptedException {
        String owner = newOwnerKey();
        String idem = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(3, ChronoUnit.SECONDS).truncatedTo(ChronoUnit.SECONDS);
        String body = "{\"url\":\"https://example.com/i\",\"expiresAt\":\"" + expiresAt + "\"}";
        Response first = send(owner, idem, body);
        first.then().statusCode(201);

        Thread.sleep(3500);
        Response replay = send(owner, idem, body);

        assertEquals(200, replay.statusCode(), replay.asString());
        assertEquals(first.jsonPath().getString("code"), replay.jsonPath().getString("code"));
    }
}
