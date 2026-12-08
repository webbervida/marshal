package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Idempotency-Key handling over real HTTP and Postgres. */
class IdempotencyHttpTest extends HttpTestBase {

    private static Response postIdem(String apiKey, String idemKey, String json) {
        return given().header("X-Api-Key", apiKey)
                .header("Idempotency-Key", idemKey)
                .contentType("application/json")
                .body(json)
                .when()
                .post("/api/v1/links");
    }

    private static String idemKey() {
        return "it-" + RUN + "-" + UUID.randomUUID();
    }

    @Test
    void replayWithSameBodyAnswers200WithTheSameLink() {
        String key = newOwnerKey();
        String idem = idemKey();
        String alias = "Id" + RUN;
        String body = "{\"url\":\"https://bücher.example/r\",\"alias\":\"" + alias + "\"}";

        postIdem(key, idem, body).then().statusCode(201).body("code", equalTo(alias));
        // same normalized request: host case differs, punycode instead of IDN
        postIdem(key, idem, "{\"url\":\"https://XN--BCHER-KVA.example/r\",\"alias\":\"" + alias + "\"}")
                .then()
                .statusCode(200)
                .body("code", equalTo(alias))
                .body("url", equalTo("https://xn--bcher-kva.example/r"));

        get(key, "/api/v1/links").then().statusCode(200).body("links", hasSize(1));
    }

    @Test
    void differentBodyAnswers409IdempotencyConflict() {
        String key = newOwnerKey();
        String idem = idemKey();

        postIdem(key, idem, "{\"url\":\"https://example.org/a\"}").then().statusCode(201);
        postIdem(key, idem, "{\"url\":\"https://example.org/a\",\"expiresAt\":\"2099-01-01T00:00:00Z\"}")
                .then()
                .statusCode(409)
                .contentType(startsWith("application/problem+json"))
                .body("type", equalTo("urn:shortlink:problem:idempotency-conflict"));

        get(key, "/api/v1/links").then().statusCode(200).body("links", hasSize(1));
    }

    @Test
    void keyIsScopedPerOwner() {
        String idem = idemKey();
        String body = "{\"url\":\"https://example.org/scoped\"}";

        String a = postIdem(newOwnerKey(), idem, body)
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        String b = postIdem(newOwnerKey(), idem, body)
                .then()
                .statusCode(201)
                .extract()
                .path("code");

        assertNotEquals(a, b);
    }

    @Test
    void tooLongKeyIs400AndCreatesNothing() {
        String key = newOwnerKey();

        postIdem(key, "k".repeat(256), "{\"url\":\"https://example.org/long\"}")
                .then()
                .statusCode(400)
                .contentType(startsWith("application/problem+json"));
        postIdem(key, "k" + RUN + "x".repeat(255 - 1 - RUN.length()), "{\"url\":\"https://example.org/max\"}")
                .then()
                .statusCode(201);

        get(key, "/api/v1/links").then().statusCode(200).body("links", hasSize(1));
    }

    @Test
    void concurrentRequestsWithTheSameKeyCreateOneLink() throws Exception {
        String key = newOwnerKey();
        String idem = idemKey();
        String body = "{\"url\":\"https://example.org/concurrent\"}";
        int n = 8;

        List<Future<Response>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> postIdem(key, idem, body)));
            }
        }

        Set<String> codes = new HashSet<>();
        int created = 0;
        for (Future<Response> f : futures) {
            Response r = f.get();
            int status = r.statusCode();
            if (status == 201) {
                created++;
            } else {
                assertEquals(200, status, () -> "unexpected status, body: " + r.asString());
            }
            codes.add(r.path("code"));
        }
        assertEquals(1, created, "exactly one request creates the link");
        assertEquals(1, codes.size(), "all requests see the same link");
        get(key, "/api/v1/links").then().statusCode(200).body("links", hasSize(1));
    }
}
