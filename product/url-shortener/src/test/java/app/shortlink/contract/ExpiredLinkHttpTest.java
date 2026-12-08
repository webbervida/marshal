package app.shortlink.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * URL-301: expired links answer 410 link-expired instead of 404 (REQ-001..REQ-004).
 *
 * <p>The contract cannot advance the server clock, so each expiry test creates its own link(s) with an expiresAt
 * about 2 s in the future (real time), waits until that instant has passed, then calls GET /{code}. An expiring link
 * is never hit before expiry, so the redirect cache cannot hold a pre-expiry snapshot. A short poll (at most 3 s)
 * tolerates scheduling jitter; any status other than 302 ends the poll.
 *
 * <p>The REQ-003 and REQ-004 tests are regression checks (unknown code 404, live link 302, disabled 410
 * link-disabled). Each one pairs that check with an expired sibling link in the same flow, so the expected contrast
 * (404 vs 410 link-expired, link-disabled vs link-expired) is part of the assertion.
 *
 * <p>Not observable over HTTP, left to other gates:
 * <ul>
 *   <li>REQ-001: commit order (failing test committed before the production fix). This class is that reproducing
 *       test: req001 follows the ticket's steps and observes 404 on the pre-fix code.
 *   <li>REQ-004: pre-existing test files unmodified and green; api/openapi.yaml changed additively only.
 * </ul>
 */
class ExpiredLinkHttpTest extends ContractTestBase {

    private static final Duration EXPIRY_DELAY = Duration.ofSeconds(2);
    private static final Duration POLL_LIMIT = Duration.ofSeconds(3);

    private static Instant soon() {
        return Instant.now().plus(EXPIRY_DELAY).truncatedTo(ChronoUnit.MILLIS);
    }

    /** Creates a link with the given expiresAt; returns its code (asserts 201). */
    private static String createExpiring(String apiKey, String url, Instant expiresAt) {
        Response r = create(apiKey, json("url", url, "expiresAt", expiresAt.toString()));
        assertEquals(201, r.statusCode(), () -> "create; body was: " + r.asString());
        String code = r.path("code");
        assertNotNull(code);
        return code;
    }

    private static void waitUntilPast(Instant expiresAt) throws InterruptedException {
        Instant target = expiresAt.plusMillis(250);
        long millis = Duration.between(Instant.now(), target).toMillis();
        if (millis > 0) {
            Thread.sleep(millis);
        }
    }

    /** GET /{code} after expiry; retries only while the server still answers 302 (jitter), at most 3 s. */
    private static Response followAfterExpiry(String code) throws InterruptedException {
        long deadline = System.nanoTime() + POLL_LIMIT.toNanos();
        Response r = follow(code);
        while (r.statusCode() == 302 && System.nanoTime() < deadline) {
            Thread.sleep(100);
            r = follow(code);
        }
        return r;
    }

    private static void assertProblemType(Response r, int status, String slug) {
        assertProblem(r, status);
        assertEquals("urn:shortlink:problem:" + slug, new JsonPath(r.asString()).getString("type"), "problem.type");
    }

    // ---------------------------------------------------------------- REQ-001

    @Test
    void req001_ticketStepsExpiredLinkIsNot404But410() throws InterruptedException {
        String key = newOwnerKey();
        Instant expiresAt = soon();
        String code = createExpiring(key, "https://example.com/x", expiresAt);

        waitUntilPast(expiresAt);
        Response r = followAfterExpiry(code);

        assertEquals(410, r.statusCode(), () -> "expired link must be 410, not 404; body was: " + r.asString());
    }

    // ---------------------------------------------------------------- REQ-002

    @Test
    void req002_expiredLinkIs410LinkExpiredProblem() throws InterruptedException {
        String key = newOwnerKey();
        Instant expiresAt = soon();
        String code = createExpiring(key, "https://example.com/req002", expiresAt);

        waitUntilPast(expiresAt);
        Response r = followAfterExpiry(code);

        assertProblemType(r, 410, "link-expired");
        JsonPath body = new JsonPath(r.asString());
        assertEquals("Link expired", body.getString("title"), "problem.title");
        assertEquals("This link has expired", body.getString("detail"), "problem.detail");
    }

    @Test
    void req002_expiredLinkResponseIsProblemJsonWithoutLocation() throws InterruptedException {
        String key = newOwnerKey();
        Instant expiresAt = soon();
        String code = createExpiring(key, "https://example.com/req002-noloc", expiresAt);

        waitUntilPast(expiresAt);
        Response r = followAfterExpiry(code);

        assertEquals(410, r.statusCode(), () -> "status; body was: " + r.asString());
        assertNull(r.header("Location"), "410 must not carry a Location header");
        String contentType = r.header("Content-Type");
        assertNotNull(contentType);
        assertTrue(contentType.toLowerCase(Locale.ROOT).startsWith("application/problem+json"), contentType);
    }

    @Test
    void req002_expiredAliasIs410LinkExpired() throws InterruptedException {
        String key = newOwnerKey();
        String alias = uniqueAlias("exp");
        Instant expiresAt = soon();
        Response created = create(
                key,
                json("url", "https://example.com/req002-alias", "alias", alias, "expiresAt", expiresAt.toString()));
        assertEquals(201, created.statusCode(), () -> "create; body was: " + created.asString());

        waitUntilPast(expiresAt);
        Response r = followAfterExpiry(alias);

        assertProblemType(r, 410, "link-expired");
    }

    // ---------------------------------------------------------------- REQ-003

    @Test
    void req003_unknownCodeIs404NotFoundWhileExpiredCodeIs410() throws InterruptedException {
        String key = newOwnerKey();
        Instant expiresAt = soon();
        String expired = createExpiring(key, "https://example.com/req003", expiresAt);

        waitUntilPast(expiresAt);

        assertProblemType(follow(unknownCode()), 404, "not-found");
        assertProblemType(followAfterExpiry(expired), 410, "link-expired");
        assertProblemType(follow(unknownCode()), 404, "not-found");
    }

    // ---------------------------------------------------------------- REQ-004

    @Test
    void req004_liveLinkStill302ToNormalizedTargetWhileExpiredSiblingIs410() throws InterruptedException {
        String key = newOwnerKey();
        Instant farFuture = Instant.now().plus(Duration.ofDays(30)).truncatedTo(ChronoUnit.SECONDS);
        String live = createExpiring(key, "HTTPS://Example.COM/live", farFuture);
        String noExpiry = createLink(key, "https://example.com/no-expiry");
        Instant expiresAt = soon();
        String expired = createExpiring(key, "https://example.com/req004-expired", expiresAt);

        waitUntilPast(expiresAt);

        Response r = follow(live);
        assertEquals(302, r.statusCode(), () -> "live link status; body was: " + r.asString());
        assertEquals("https://example.com/live", r.header("Location"));
        Response n = follow(noExpiry);
        assertEquals(302, n.statusCode(), () -> "link without expiry status; body was: " + n.asString());
        assertEquals("https://example.com/no-expiry", n.header("Location"));

        assertProblemType(followAfterExpiry(expired), 410, "link-expired");
    }

    @Test
    void req004_disabledStaysLinkDisabledAndTakesPrecedenceOverExpiry() throws InterruptedException {
        String key = newOwnerKey();
        String disabledOnly = createLink(key, "https://example.com/disabled");
        Instant expiresAt = soon();
        String disabledAndExpired = createExpiring(key, "https://example.com/disabled-and-expired", expiresAt);
        String expiredOnly = createExpiring(key, "https://example.com/expired-only", expiresAt);
        disable(key, disabledOnly).then().statusCode(204);
        disable(key, disabledAndExpired).then().statusCode(204);

        waitUntilPast(expiresAt);

        assertProblemType(follow(disabledOnly), 410, "link-disabled");
        assertProblemType(follow(disabledAndExpired), 410, "link-disabled");
        assertProblemType(followAfterExpiry(expiredOnly), 410, "link-expired");
    }
}
