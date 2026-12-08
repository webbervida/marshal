package app.shortlink.review;

import app.shortlink.support.HttpTestBase;
import org.junit.jupiter.api.Test;

class UrlPortRangeReviewTest extends HttpTestBase {

    /** REQ-007: a url with a port above 65535 is not a usable absolute http url and must be refused. */
    @Test
    void portAboveRangeIsRefused() {
        post(newOwnerKey(), "{\"url\":\"https://example.com:99999999/x\"}")
                .then()
                .statusCode(400);
    }
}
