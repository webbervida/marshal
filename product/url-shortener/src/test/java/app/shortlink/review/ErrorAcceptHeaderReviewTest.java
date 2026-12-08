package app.shortlink.review;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

class ErrorAcceptHeaderReviewTest extends HttpTestBase {

    /** REQ-018/REQ-021: an unknown code is a 404 Problem Details whatever the client says it accepts. */
    @Test
    void unknownCodeWithImageAcceptIsStillAProblem404() {
        Response r = given().header("Accept", "image/png")
                .redirects()
                .follow(false)
                .when()
                .get("/nx" + RUN + "acc");

        assertEquals(404, r.statusCode(), r.asString());
        assertEquals("application/problem+json", r.contentType(), r.asString());
    }
}
