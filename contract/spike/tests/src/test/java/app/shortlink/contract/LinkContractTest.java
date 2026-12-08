package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * FROZEN acceptance contract for the spike slice (REQ-001..006). Black-box HTTP only: routes,
 * status codes and bodies; no application class names. Agents cannot edit this file.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shortlink.security.bootstrap-keys=alice:alice-contract-key")
class LinkContractTest {

    private static final String KEY = "alice-contract-key";

    @LocalServerPort
    int port;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
        RestAssured.urlEncodingEnabled = false;
    }

    private static String body(String url, String alias) {
        return alias == null ? "{\"url\":\"" + url + "\"}" : "{\"url\":\"" + url + "\",\"alias\":\"" + alias + "\"}";
    }

    @Test
    void req001_createReturns201WithGeneratedCode() {
        given().header("X-Api-Key", KEY)
                .contentType(ContentType.JSON)
                .body(body("https://example.com/a?x=1", null))
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(201)
                .body("code", matchesPattern("[A-Za-z0-9]{7}"))
                .body("url", equalTo("https://example.com/a?x=1"));
    }

    @Test
    void req002_redirectsWith302ToTarget() {
        String code = given().header("X-Api-Key", KEY)
                .contentType(ContentType.JSON)
                .body(body("https://example.org/landing", null))
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        given().redirects()
                .follow(false)
                .when()
                .get("/" + code)
                .then()
                .statusCode(302)
                .header("Location", equalTo("https://example.org/landing"));
    }

    @Test
    void req003_unknownCodeIs404ProblemDetails() {
        given().redirects()
                .follow(false)
                .when()
                .get("/Zz9Zz9Q")
                .then()
                .statusCode(404)
                .contentType(startsWith("application/problem+json"));
    }

    @Test
    void req004_nonHttpSchemeIs400ProblemDetails() {
        given().header("X-Api-Key", KEY)
                .contentType(ContentType.JSON)
                .body(body("ftp://example.com/file", null))
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(400)
                .contentType(startsWith("application/problem+json"));
    }

    @Test
    void req005_missingOrWrongKeyIs401() {
        given().contentType(ContentType.JSON)
                .body(body("https://example.com", null))
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(401);
        given().header("X-Api-Key", "not-a-key")
                .contentType(ContentType.JSON)
                .body(body("https://example.com", null))
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(401);
    }

    @Test
    void req006_aliasBecomesCodeAndDuplicateIs409() {
        String alias = "c-" + UUID.randomUUID().toString().substring(0, 8);
        given().header("X-Api-Key", KEY)
                .contentType(ContentType.JSON)
                .body(body("https://example.com/x", alias))
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(201)
                .body("code", equalTo(alias));
        given().header("X-Api-Key", KEY)
                .contentType(ContentType.JSON)
                .body(body("https://example.com/y", alias))
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(409)
                .contentType(startsWith("application/problem+json"));
    }
}
