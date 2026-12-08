package app.shortlink.review;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class ErrorDispatchReviewTest extends HttpTestBase {

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    @AfterEach
    void removeErrorAlias() {
        jdbc.sql("DELETE FROM idempotency_key WHERE link_code = 'error'").update();
        jdbc.sql("DELETE FROM link WHERE code = 'error'").update();
    }

    /** A firewall rejection (';' in the path) goes through the container error dispatch: it must stay a 400. */
    @Test
    void rejectedRequestKeepsItsStatusAsProblem() {
        Response r = given().urlEncodingEnabled(false)
                .redirects()
                .follow(false)
                .when()
                .get("/abc;x=1");

        assertEquals(400, r.statusCode(), r.asString());
        assertEquals("application/problem+json", r.contentType(), r.asString());
    }

    /** The error dispatch must never resolve to a user-created link. */
    @Test
    void rejectedRequestNeverRedirectsToAUserLink() {
        String key = newOwnerKey();
        post(key, "{\"url\":\"https://attacker.example/x\",\"alias\":\"error\"}")
                .then()
                .statusCode(201);

        try {
            Response r = given().urlEncodingEnabled(false)
                    .redirects()
                    .follow(false)
                    .when()
                    .get("/abc;x=1");

            assertEquals(400, r.statusCode(), "Location: " + r.header("Location"));
        } finally {
            // Disabling through the API evicts the redirect cache, so other tests using this alias are unaffected.
            given().header("X-Api-Key", key)
                    .when()
                    .delete("/api/v1/links/error")
                    .then()
                    .statusCode(204);
        }
    }
}
