package app.shortlink.api;

import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class LinkCreationHttpTest extends HttpTestBase {

    @Test
    void createsWithGeneratedCodeLocationAndNullExpiresAt() {
        String key = newOwnerKey();

        Response r = post(key, "{\"url\":\"https://example.org/path?q=1\"}");

        r.then()
                .statusCode(201)
                .body("code", matchesPattern("^[A-Za-z0-9]{7}$"))
                .body("url", equalTo("https://example.org/path?q=1"))
                .body("expiresAt", nullValue());
        assertTrue(r.jsonPath().getMap("$").containsKey("expiresAt"));
        String code = r.path("code");
        r.then().header("Location", equalTo("/api/v1/links/" + code));
    }

    @Test
    void echoesExpiresAtAsInstant() {
        String key = newOwnerKey();
        String future = Instant.now().plusSeconds(3600).toString();

        post(key, "{\"url\":\"https://example.org/e\",\"expiresAt\":\"" + future + "\"}")
                .then()
                .statusCode(201)
                .body(
                        "expiresAt",
                        equalTo(Instant.parse(future)
                                .truncatedTo(java.time.temporal.ChronoUnit.MICROS)
                                .toString()));
    }

    @Test
    void normalizesIdnHostAndSchemeCase() {
        String key = newOwnerKey();

        post(key, "{\"url\":\"HTTPS://Bücher.Example/Path\"}")
                .then()
                .statusCode(201)
                .body("url", equalTo("https://xn--bcher-kva.example/Path"));
    }

    @Test
    void invalidBodiesAre400ProblemDetailsAndCreateNothing() {
        String key = newOwnerKey();

        for (String body : new String[] {
            "{}",
            "{\"url\":null}",
            "{\"url\":\"mailto:a@example.org\"}",
            "{\"url\":\"https://user@example.org/\"}",
            "{\"url\":\"https://example.org/\",\"expiresAt\":\"tomorrow\"}",
            "{\"url\":\"https://example.org/\",\"expiresAt\":\"2001-01-01T00:00:00Z\"}",
            "{not json"
        }) {
            post(key, body)
                    .then()
                    .statusCode(400)
                    .contentType(startsWith("application/problem+json"))
                    .body("status", equalTo(400))
                    .body("title", org.hamcrest.Matchers.notNullValue());
        }
        get(key, "/api/v1/links").then().statusCode(200).body("links", hasSize(0));
    }
}
