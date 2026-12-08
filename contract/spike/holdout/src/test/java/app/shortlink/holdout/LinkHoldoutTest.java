package app.shortlink.holdout;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * HOLDOUT for the spike slice. The implementer never sees this file. It runs in a second, fresh
 * sandbox and varies the inputs of the visible contract so hard-coded answers fail.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shortlink.security.bootstrap-keys=carol:carol-holdout-key,dave:dave-holdout-key")
class LinkHoldoutTest {

    @LocalServerPort
    int port;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
        RestAssured.urlEncodingEnabled = false;
    }

    private static String create(String key, String json) {
        return given().header("X-Api-Key", key)
                .contentType(ContentType.JSON)
                .body(json)
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
    }

    @Test
    void secondOwnerKeyAlsoWorks_andRedirectIsExact() {
        String code = create("dave-holdout-key", "{\"url\":\"http://holdout.example.net/p/q?r=s#t\"}");
        given().redirects()
                .follow(false)
                .when()
                .get("/" + code)
                .then()
                .statusCode(302)
                .header("Location", equalTo("http://holdout.example.net/p/q?r=s#t"));
    }

    @Test
    void generatedCodesAreDistinct() {
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 25; i++) {
            codes.add(create("carol-holdout-key", "{\"url\":\"https://example.com/" + i + "\"}"));
        }
        org.assertj.core.api.Assertions.assertThat(codes).hasSize(25);
    }

    @Test
    void javascriptSchemeRejected() {
        given().header("X-Api-Key", "carol-holdout-key")
                .contentType(ContentType.JSON)
                .body("{\"url\":\"javascript:alert(1)\"}")
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(400);
    }

    @Test
    void invalidAliasRejected() {
        for (String bad : new String[] {"ab", "has space", "x".repeat(33), "semi;colon"}) {
            given().header("X-Api-Key", "carol-holdout-key")
                    .contentType(ContentType.JSON)
                    .body("{\"url\":\"https://example.com\",\"alias\":\"" + bad + "\"}")
                    .when()
                    .post("/api/v1/links")
                    .then()
                    .statusCode(400);
        }
    }

    @Test
    void contractKeyFromVisibleTestsIsNotAccepted() {
        given().header("X-Api-Key", "alice-contract-key")
                .contentType(ContentType.JSON)
                .body("{\"url\":\"https://example.com\"}")
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(not(equalTo(201)));
    }
}
