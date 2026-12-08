package app.shortlink.review;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.net.URI;
import org.junit.jupiter.api.Test;

class NonAsciiLocationReviewTest extends HttpTestBase {

    /** A url with a non-Latin-1 path is accepted (201) and must then redirect to that same target. */
    @Test
    void nonAsciiPathSurvivesInLocation() {
        Response created = post(newOwnerKey(), "{\"url\":\"https://example.com/\\u65e5\\u672c\"}");
        created.then().statusCode(201);
        String code = created.path("code");
        String stored = created.jsonPath().getString("url");

        Response r = given().redirects().follow(false).when().get("/" + code);

        assertEquals(302, r.statusCode(), r.asString());
        String location = r.header("Location");
        assertNotNull(location, "Location header missing");
        assertEquals(URI.create(stored).toASCIIString(), URI.create(location).toASCIIString());
    }
}
