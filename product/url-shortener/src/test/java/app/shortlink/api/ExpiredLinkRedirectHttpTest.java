package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

/** URL-301: an expired link answers 410 link-expired problem details, not 404 and not a redirect. */
class ExpiredLinkRedirectHttpTest extends HttpTestBase {

    private static final Duration POLL_LIMIT = Duration.ofSeconds(3);

    private static Response follow(String code) {
        return given().redirects().follow(false).when().get("/" + code);
    }

    /** Sleeps until shortly after {@code expiresAt}, then GETs; retries only while still 302 (jitter), max 3 s. */
    private static Response followAfter(String code, Instant expiresAt) throws InterruptedException {
        long millis = Duration.between(Instant.now(), expiresAt.plusMillis(250)).toMillis();
        if (millis > 0) {
            Thread.sleep(millis);
        }
        long deadline = System.nanoTime() + POLL_LIMIT.toNanos();
        Response r = follow(code);
        while (r.statusCode() == 302 && System.nanoTime() < deadline) {
            Thread.sleep(100);
            r = follow(code);
        }
        return r;
    }

    @Test
    void expiredLinkIs410LinkExpiredProblemWithoutLocation() throws InterruptedException {
        String key = newOwnerKey();
        Instant expiresAt = Instant.now().plusSeconds(3).truncatedTo(ChronoUnit.MILLIS);
        String code = post(key, "{\"url\":\"https://example.com/x\",\"expiresAt\":\"" + expiresAt + "\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");

        Response r = followAfter(code, expiresAt);

        r.then()
                .statusCode(410)
                .contentType(startsWith("application/problem+json"))
                .body("type", equalTo("urn:shortlink:problem:link-expired"))
                .body("title", equalTo("Link expired"))
                .body("status", equalTo(410))
                .body("detail", equalTo("This link has expired"));
        assertThat(r.header("Location")).isNull();
    }
}
