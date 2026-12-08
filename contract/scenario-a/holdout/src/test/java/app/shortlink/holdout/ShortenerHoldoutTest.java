package app.shortlink.holdout;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * HOLDOUT for ticket URL-101, written by a human against the ticket's acceptance criteria (not the
 * agents' spec). Agents never see this file; it runs in a fresh sandbox. Method names start with
 * the AC id so failure feedback can name the criterion without revealing inputs.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties =
                "shortlink.security.bootstrap-keys=hera:hera-holdout-7f3a,zeus:zeus-holdout-91bc,iris:iris-holdout-55e0,nyx:nyx-holdout-0d2c")
class ShortenerHoldoutTest {

    static final String HERA = "hera-holdout-7f3a";
    static final String ZEUS = "zeus-holdout-91bc";
    static final String IRIS = "iris-holdout-55e0";
    static final String NYX = "nyx-holdout-0d2c"; // used only by the rate-limit test

    @LocalServerPort
    int port;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
    }

    private static Response create(String key, String json) {
        return given().header("X-Api-Key", key)
                .contentType(ContentType.JSON)
                .body(json)
                .when()
                .post("/api/v1/links");
    }

    private static String unique() {
        return "h" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    @Test
    void ac1_generatedCodeShapeAndIdempotentRetry() {
        String body = "{\"url\":\"https://holdout.example.org/a/" + unique() + "\"}";
        String idem = UUID.randomUUID().toString();
        Response first = given().header("X-Api-Key", HERA)
                .header("Idempotency-Key", idem)
                .contentType(ContentType.JSON)
                .body(body)
                .when()
                .post("/api/v1/links");
        first.then().statusCode(201).body("code", matchesPattern("[A-Za-z0-9]{7}"));
        given().header("X-Api-Key", HERA)
                .header("Idempotency-Key", idem)
                .contentType(ContentType.JSON)
                .body(body)
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(200)
                .body("code", equalTo(first.path("code")));
    }

    @Test
    void ac1_idempotencyKeyIsScopedPerOwner() {
        String idem = UUID.randomUUID().toString();
        String body = "{\"url\":\"https://holdout.example.org/scope\"}";
        given().header("X-Api-Key", HERA)
                .header("Idempotency-Key", idem)
                .contentType(ContentType.JSON)
                .body(body)
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(201);
        given().header("X-Api-Key", ZEUS)
                .header("Idempotency-Key", idem)
                .contentType(ContentType.JSON)
                .body(body)
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(201);
    }

    @Test
    void ac2_userinfoRejected() {
        create(HERA, "{\"url\":\"https://admin:secret@holdout.example.org/\"}")
                .then()
                .statusCode(400);
    }

    @Test
    void ac2_idnHostStoredAsPunycode() {
        String code = create(HERA, "{\"url\":\"https://bücher.example/katalog\"}")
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
                .header("Location", equalTo("https://xn--bcher-kva.example/katalog"));
    }

    @Test
    void ac3_reservedAndOverlongAliasesRejected() {
        create(HERA, "{\"url\":\"https://holdout.example.org\",\"alias\":\"actuator\"}")
                .then()
                .statusCode(400);
        create(HERA, "{\"url\":\"https://holdout.example.org\",\"alias\":\"" + "q".repeat(33) + "\"}")
                .then()
                .statusCode(400);
        String ok = "x".repeat(21) + unique(); // 21 + 11 = 32 chars: the longest valid alias
        create(HERA, "{\"url\":\"https://holdout.example.org\",\"alias\":\"" + ok + "\"}")
                .then()
                .statusCode(201);
    }

    @Test
    void ac4_redirectHeadersAndExpiry() throws InterruptedException {
        String code = create(
                        HERA,
                        "{\"url\":\"https://holdout.example.org/exp\",\"expiresAt\":\""
                                + Instant.now().plusSeconds(2) + "\"}")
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
                .header("Cache-Control", org.hamcrest.Matchers.containsString("no-store"));
        Thread.sleep(3500);
        given().redirects().follow(false).when().get("/" + code).then().statusCode(410);
    }

    @Test
    void ac5_crossOwnerForbiddenAndDisableIsImmediate() {
        String code = create(IRIS, "{\"url\":\"https://holdout.example.org/own\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        given().header("X-Api-Key", ZEUS)
                .when()
                .get("/api/v1/links/" + code)
                .then()
                .statusCode(403);
        given().header("X-Api-Key", ZEUS)
                .when()
                .delete("/api/v1/links/" + code)
                .then()
                .statusCode(403);
        given().redirects().follow(false).when().get("/" + code).then().statusCode(302); // warms the cache
        given().header("X-Api-Key", IRIS)
                .when()
                .delete("/api/v1/links/" + code)
                .then()
                .statusCode(org.hamcrest.Matchers.lessThan(300));
        given().redirects().follow(false).when().get("/" + code).then().statusCode(410);
    }

    @Test
    void ac5_listShowsOnlyOwnLinks() {
        String mine = create(ZEUS, "{\"url\":\"https://holdout.example.org/z\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        String theirs = create(HERA, "{\"url\":\"https://holdout.example.org/h\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        String listing = given().header("X-Api-Key", ZEUS)
                .when()
                .get("/api/v1/links")
                .then()
                .statusCode(200)
                .extract()
                .asString();
        assertThat(listing).contains(mine).doesNotContain(theirs);
    }

    @Test
    void ac7_statsCountRedirectsByReferrerHost() throws InterruptedException {
        String code = create(HERA, "{\"url\":\"https://holdout.example.org/s\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        for (String ref : new String[] {
            "https://news.example.net/a?utm=1", "https://news.example.net/b", "https://other.example.com/"
        }) {
            given().redirects()
                    .follow(false)
                    .header("Referer", ref)
                    .header("User-Agent", "Mozilla/5.0 Firefox/130.0")
                    .when()
                    .get("/" + code)
                    .then()
                    .statusCode(302);
        }
        int total = 0;
        for (int i = 0; i < 40 && total < 3; i++) {
            Thread.sleep(250);
            total = given().header("X-Api-Key", HERA)
                    .when()
                    .get("/api/v1/links/" + code + "/stats")
                    .then()
                    .statusCode(200)
                    .extract()
                    .path("totalClicks");
        }
        assertThat(total).isEqualTo(3);
        String stats = given().header("X-Api-Key", HERA)
                .when()
                .get("/api/v1/links/" + code + "/stats")
                .asString();
        assertThat(stats).contains("news.example.net").doesNotContain("utm=1").doesNotContain("/a");
    }

    @Test
    void ac7_statsAreOwnerOnly() {
        String code = create(HERA, "{\"url\":\"https://holdout.example.org/so\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        given().header("X-Api-Key", ZEUS)
                .when()
                .get("/api/v1/links/" + code + "/stats")
                .then()
                .statusCode(403);
        given().when().get("/api/v1/links/" + code + "/stats").then().statusCode(401);
    }

    @Test
    void ac9_createRateLimitAnswers429WithRetryAfter() {
        String owner = "nyx";
        int status = 0;
        Response last = null;
        for (int i = 0; i < 70 && status != 429; i++) {
            last = create(NYX, "{\"url\":\"https://holdout.example.org/rl/" + i + "\"}");
            status = last.statusCode();
        }
        assertThat(status)
                .as("owner %s should be limited within 70 creates", owner)
                .isEqualTo(429);
        assertThat(last.getHeader("Retry-After")).isNotNull();
    }

    @Test
    void ac10_probesAndAuthErrors() {
        given().when().get("/actuator/health/liveness").then().statusCode(200);
        given().when().get("/actuator/health/readiness").then().statusCode(200);
        given().contentType(ContentType.JSON)
                .body("{\"url\":\"https://holdout.example.org\"}")
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(401);
        given().header("X-Api-Key", "hera-holdout-wrong")
                .contentType(ContentType.JSON)
                .body("{\"url\":\"https://x.example\"}")
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(401)
                .contentType(org.hamcrest.Matchers.startsWith("application/problem+json"))
                .body("status", notNullValue());
    }
}
