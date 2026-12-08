package app.shortlink.review;

import static org.junit.jupiter.api.Assertions.assertTrue;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

class ExpiresAtRangeReviewTest extends HttpTestBase {

    private void assertNotServerError(String expiresAt) {
        Response r = post(newOwnerKey(), "{\"url\":\"https://example.com/r\",\"expiresAt\":\"" + expiresAt + "\"}");
        assertTrue(r.statusCode() == 201 || r.statusCode() == 400, r.statusCode() + " " + r.asString());
    }

    /** Parses as an Instant but is beyond OffsetDateTime's range. */
    @Test
    void instantBeyondOffsetDateTimeRangeIsNotA5xx() {
        assertNotServerError("+1000000000-12-31T23:59:59Z");
    }

    /** Parses as an Instant but is beyond the Postgres timestamptz range. */
    @Test
    void instantBeyondDatabaseRangeIsNotA5xx() {
        assertNotServerError("+300000-01-01T00:00:00Z");
    }
}
