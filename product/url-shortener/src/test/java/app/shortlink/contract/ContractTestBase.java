package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.RestAssured;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Shared plumbing for the URL-101 acceptance contract. Black-box only: routes, statuses, headers and bodies.
 *
 * <p>Every test takes its own owner (API key) from a pool bootstrapped through {@code
 * shortlink.security.bootstrap-keys} (owner:key pairs), plus its own aliases and Idempotency-Keys. All of them
 * carry a random per-run id, so tests do not depend on each other, on their order, or on earlier runs against the
 * same database (this includes the per-owner rate limit).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class ContractTestBase {

    private static final String ALPHANUM = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    static final String RUN = randomAlphanumeric(8);
    static final Set<String> RESERVED = Set.of("api", "admin", "actuator", "health", "static", "assets");

    private static final int OWNER_POOL_SIZE = 200;
    private static final AtomicInteger NEXT_OWNER = new AtomicInteger();
    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    private static final Duration CLICK_VISIBILITY = Duration.ofSeconds(5);

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void bootstrapKeys(DynamicPropertyRegistry registry) {
        registry.add("shortlink.security.bootstrap-keys", ContractTestBase::bootstrapKeysValue);
    }

    @BeforeEach
    void setUpPort() {
        RestAssured.port = port;
    }

    // ---------------------------------------------------------------- identities and unique values

    private static String bootstrapKeysValue() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < OWNER_POOL_SIZE; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(ownerName(i)).append(':').append(apiKey(i));
        }
        return sb.toString();
    }

    private static String ownerName(int i) {
        return "owner" + RUN + "n" + i;
    }

    private static String apiKey(int i) {
        return "ck" + RUN + "k" + i;
    }

    /** API key of a fresh owner that no other test uses. */
    static String newOwnerKey() {
        int i = NEXT_OWNER.getAndIncrement();
        if (i >= OWNER_POOL_SIZE) {
            throw new IllegalStateException("owner pool exhausted; raise OWNER_POOL_SIZE");
        }
        return apiKey(i);
    }

    /** A run-unique alias ([A-Za-z0-9_-], at most 32 characters) ending with the given suffix. */
    static String uniqueAlias(String suffix) {
        String alias = "c" + RUN + NEXT_ID.incrementAndGet() + suffix;
        if (alias.length() > 32) {
            throw new IllegalArgumentException("alias too long: " + alias);
        }
        return alias;
    }

    /** A run-unique alias of exactly the given length (at least 16). */
    static String uniqueAliasOfLength(int length) {
        String base = "c" + RUN + NEXT_ID.incrementAndGet() + "_";
        if (base.length() > length) {
            throw new IllegalArgumentException("length too small: " + length);
        }
        return base + "z".repeat(length - base.length());
    }

    static String newIdempotencyKey() {
        return "idem-" + RUN + "-" + UUID.randomUUID();
    }

    static String unknownCode() {
        return "nx" + RUN + NEXT_ID.incrementAndGet();
    }

    static String randomAlphanumeric(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHANUM.charAt(RANDOM.nextInt(ALPHANUM.length())));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- JSON bodies

    /** JSON object from key/value pairs; a null value is written as JSON null. Non-ASCII is \\u-escaped. */
    static String json(String... keyValues) {
        if (keyValues.length % 2 != 0) {
            throw new IllegalArgumentException("key/value pairs expected");
        }
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < keyValues.length; i += 2) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(quote(keyValues[i])).append(':');
            sb.append(keyValues[i + 1] == null ? "null" : quote(keyValues[i + 1]));
        }
        return sb.append('}').toString();
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') {
                sb.append('\\').append(c);
            } else if (c < 0x20 || c > 0x7e) {
                sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    // ---------------------------------------------------------------- requests

    static Response create(String apiKey, String body) {
        return given().header("X-Api-Key", apiKey)
                .contentType("application/json")
                .body(body)
                .when()
                .post("/api/v1/links");
    }

    static Response createIdempotent(String apiKey, String idempotencyKey, String body) {
        return given().header("X-Api-Key", apiKey)
                .header("Idempotency-Key", idempotencyKey)
                .contentType("application/json")
                .body(body)
                .when()
                .post("/api/v1/links");
    }

    /** Creates a link with a generated code and returns the code (asserts 201). */
    static String createLink(String apiKey, String url) {
        Response r = create(apiKey, json("url", url));
        r.then().statusCode(201);
        String code = r.path("code");
        assertNotNull(code);
        return code;
    }

    /** Creates a link with the given alias and returns it (asserts 201 and code == alias). */
    static String createAlias(String apiKey, String alias, String url) {
        Response r = create(apiKey, json("url", url, "alias", alias));
        r.then().statusCode(201);
        assertEquals(alias, r.path("code"));
        return alias;
    }

    static Response listLinks(String apiKey) {
        return given().header("X-Api-Key", apiKey).when().get("/api/v1/links");
    }

    static Response getLink(String apiKey, String code) {
        return given().header("X-Api-Key", apiKey).when().get("/api/v1/links/" + code);
    }

    static Response disable(String apiKey, String code) {
        return given().header("X-Api-Key", apiKey).when().delete("/api/v1/links/" + code);
    }

    static Response stats(String apiKey, String code) {
        return given().header("X-Api-Key", apiKey).when().get("/api/v1/links/" + code + "/stats");
    }

    /** Public redirect, redirects not followed. */
    static Response follow(String code) {
        return given().redirects().follow(false).when().get("/" + code);
    }

    /** Public redirect with optional Referer / User-Agent (null = header not set by the test). */
    static Response follow(String code, String referer, String userAgent) {
        RequestSpecification spec = given().redirects().follow(false);
        if (referer != null) {
            spec = spec.header("Referer", referer);
        }
        if (userAgent != null) {
            spec = spec.header("User-Agent", userAgent);
        }
        return spec.when().get("/" + code);
    }

    // ---------------------------------------------------------------- assertions

    /** RFC 9457: status code, Content-Type application/problem+json, body.status == status, body.title set. */
    static void assertProblem(Response r, int status) {
        assertEquals(status, r.statusCode(), () -> "status; body was: " + r.asString());
        String contentType = r.header("Content-Type");
        assertNotNull(contentType, "Content-Type missing");
        assertTrue(
                contentType.toLowerCase(Locale.ROOT).startsWith("application/problem+json"),
                () -> "Content-Type was " + contentType);
        JsonPath body = new JsonPath(r.asString());
        assertEquals(Integer.valueOf(status), body.get("status"), "problem.status");
        Object title = body.get("title");
        assertNotNull(title, "problem.title");
    }

    static Map<String, Object> root(Response r) {
        return r.jsonPath().getMap("$");
    }

    static List<Map<String, Object>> links(Response r) {
        r.then().statusCode(200);
        return r.jsonPath().getList("links");
    }

    static void assertNoLinks(String apiKey) {
        assertEquals(0, links(listLinks(apiKey)).size(), "owner should have no links");
    }

    static long asLong(Object o) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        throw new AssertionError("expected a number but was " + o);
    }

    /**
     * Polls stats until totalClicks reaches the expected value (at most 5 s, REQ-035) and asserts it equals it.
     */
    static JsonPath awaitTotalClicks(String apiKey, String code, long expected) throws InterruptedException {
        long deadline = System.nanoTime() + CLICK_VISIBILITY.toNanos();
        Response last;
        while (true) {
            last = stats(apiKey, code);
            if (last.statusCode() != 200) {
                break;
            }
            Object total = last.jsonPath().get("totalClicks");
            if (total instanceof Number n && n.longValue() >= expected) {
                break;
            }
            if (System.nanoTime() > deadline) {
                break;
            }
            Thread.sleep(100);
        }
        last.then().statusCode(200);
        JsonPath body = last.jsonPath();
        assertEquals(expected, asLong(body.get("totalClicks")), "totalClicks within 5 s");
        return body;
    }
}
