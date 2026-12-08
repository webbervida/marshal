package app.shortlink.review;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class ErrorAliasReviewTest extends HttpTestBase {

    @Autowired
    JdbcClient jdbc;

    /** "error" is a valid, non-reserved alias, but GET /error is taken by the error controller. */
    @Test
    void acceptedAliasErrorRedirects() {
        jdbc.sql("DELETE FROM idempotency_key WHERE link_code = 'error'").update();
        jdbc.sql("DELETE FROM link WHERE code = 'error'").update();
        post(newOwnerKey(), "{\"url\":\"https://example.com/e\",\"alias\":\"error\"}")
                .then()
                .statusCode(201);

        Response r = given().redirects().follow(false).when().get("/error");

        assertEquals(302, r.statusCode(), r.asString());
        assertEquals("https://example.com/e", r.header("Location"));
    }
}
