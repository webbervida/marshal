package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class RedirectHttpTest extends HttpTestBase {

    @Autowired
    JdbcClient jdbc;

    private static Response follow(String code) {
        return given().redirects().follow(false).when().get("/" + code);
    }

    private static String create(String key, String url) {
        return post(key, "{\"url\":\"" + url + "\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
    }

    @Test
    void redirectsToThePunycodeNormalizedUrlWithNoStore() {
        String key = newOwnerKey();
        String code = create(key, "https://b\\u00fccher.example/x?q=1");

        Response r = follow(code);

        r.then().statusCode(302).header("Cache-Control", equalTo("private, no-store"));
        String location = r.header("Location");
        assertThat(URI.create(location).getHost()).isEqualTo("xn--bcher-kva.example");
        assertThat(location).isEqualTo("https://xn--bcher-kva.example/x?q=1");
    }

    @Test
    void unknownCodeIs404ProblemDetails() {
        follow("nx" + RUN + "unknown")
                .then()
                .statusCode(404)
                .contentType(startsWith("application/problem+json"))
                .body("type", equalTo("urn:shortlink:problem:not-found"));
    }

    @Test
    void disabledLinkIs410RightAfterDeleteEvenWhenCached() {
        String key = newOwnerKey();
        String code = create(key, "https://example.org/gone");
        follow(code).then().statusCode(302);

        given().header("X-Api-Key", key)
                .when()
                .delete("/api/v1/links/" + code)
                .then()
                .statusCode(204);

        follow(code)
                .then()
                .statusCode(410)
                .contentType(startsWith("application/problem+json"))
                .body("type", equalTo("urn:shortlink:problem:link-disabled"))
                .body("status", equalTo(410));
    }

    @Test
    void deeperPathsAreNotPublic() {
        given().redirects().follow(false).when().get("/a/b").then().statusCode(403);
    }
}
