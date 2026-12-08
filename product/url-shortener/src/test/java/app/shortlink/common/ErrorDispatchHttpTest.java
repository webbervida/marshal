package app.shortlink.common;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

/** Container error dispatches go to ProblemErrorController's own path, which no redirect alias can match. */
class ErrorDispatchHttpTest extends HttpTestBase {

    @Test
    void firewallRejectionIsDispatchedToTheInternalErrorPath() {
        Response r = given().urlEncodingEnabled(false)
                .redirects()
                .follow(false)
                .when()
                .get("/abc;x=1");

        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(r.contentType()).isEqualTo("application/problem+json");
        assertThat(r.jsonPath().getString("type")).isEqualTo("urn:shortlink:problem:bad-request");
        assertThat(r.jsonPath().getInt("status")).isEqualTo(400);
        assertThat(r.jsonPath().getString("instance")).isEqualTo("/_internal/error");
        assertThat(r.asString()).doesNotContain("x=1");
    }
}
