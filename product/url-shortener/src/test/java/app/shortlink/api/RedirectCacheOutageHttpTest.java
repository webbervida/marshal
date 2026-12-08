package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import app.shortlink.domain.LinkStore;
import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * REQ-036: a warmed redirect keeps answering 302 while link reads fail as they do when the database is down
 * (Hikari cannot hand out a connection); an uncached code answers 503.
 */
class RedirectCacheOutageHttpTest extends HttpTestBase {

    @MockitoSpyBean
    LinkStore linkStore;

    private static Response follow(String code) {
        return given().redirects().follow(false).when().get("/" + code);
    }

    @Test
    void cachedCodeSurvivesDatabaseOutageAndUncachedCodeIs503() {
        String key = newOwnerKey();
        String cached = post(key, "{\"url\":\"https://example.org/survives\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        String cold = post(key, "{\"url\":\"https://example.org/cold\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        follow(cached).then().statusCode(302);

        doThrow(new CannotGetJdbcConnectionException("database down"))
                .when(linkStore)
                .findByCode(anyString());

        follow(cached)
                .then()
                .statusCode(302)
                .header("Location", equalTo("https://example.org/survives"))
                .header("Cache-Control", equalTo("private, no-store"));
        follow(cold)
                .then()
                .statusCode(503)
                .contentType(startsWith("application/problem+json"))
                .body("type", equalTo("urn:shortlink:problem:unavailable"));
    }
}
