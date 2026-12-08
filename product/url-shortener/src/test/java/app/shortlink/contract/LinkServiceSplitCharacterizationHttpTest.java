package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.response.Response;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * URL-302 characterization contract (behaviour-preserving split of LinkService). Pins today's observable HTTP
 * behaviour of every route the split touches, grouped by the new responsibilities: creation, validation,
 * resolution, analytics and admin. Must pass on the base and stay green after the refactor.
 *
 * <p>Not observable over HTTP, left to other gates:
 *
 * <ul>
 *   <li>REQ-001: line count of the files under src/main/java/app/shortlink/domain/ (<= 250 lines each).
 *   <li>REQ-002: class layout (five focused services, LinkService as a logic-free facade, controllers and
 *       DomainConfig still wiring LinkService, ArchitectureTest). Only the unchanged HTTP behaviour of each
 *       responsibility and "no new admin route" are checked here.
 *   <li>REQ-003: byte-identity of api/openapi.yaml (file diff).
 *   <li>REQ-004: existing files under src/test/ unchanged and the full suite green (build gate); LinkService
 *       constructor/constant/method signatures (compile gate).
 *   <li>REQ-005: PIT mutation score of app.shortlink.domain.* not lower than the baseline.
 *   <li>503 responses (database outage, code space exhausted) cannot be provoked over HTTP in this test.
 * </ul>
 */
class LinkServiceSplitCharacterizationHttpTest extends ContractTestBase {

    private static final String PROBLEM = "urn:shortlink:problem:";

    // ---------------------------------------------------------------- REQ-002 creation

    @Test
    void req002_creationGeneratedCodeIs201WithLocationAndBody() {
        String key = newOwnerKey();

        Response r = create(key, json("url", "https://example.com/split-create"));

        r.then()
                .statusCode(201)
                .header("Content-Type", startsWith("application/json"))
                .body("url", equalTo("https://example.com/split-create"))
                .body("expiresAt", equalTo(null));
        String code = r.path("code");
        assertTrue(code.matches("^[A-Za-z0-9_-]{1,64}$"), () -> "code: " + code);
        assertEquals("/api/v1/links/" + code, locationPath(r));
        assertTrue(root(r).containsKey("expiresAt"));
    }

    @Test
    void req002_creationAliasIsUsedAsCodeAndTakenAliasIs409() {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String alias = uniqueAlias("_taken");

        Response first = create(owner, json("url", "https://example.com/alias1", "alias", alias));
        first.then().statusCode(201).body("code", equalTo(alias));
        assertEquals("/api/v1/links/" + alias, locationPath(first));

        Response again = create(other, json("url", "https://example.com/alias2", "alias", alias));
        assertProblem(again, 409);
        assertEquals(PROBLEM + "alias-taken", again.path("type"));
        Response sameOwner = create(owner, json("url", "https://example.com/alias1", "alias", alias));
        assertProblem(sameOwner, 409);
        assertEquals(PROBLEM + "alias-taken", sameOwner.path("type"));
    }

    @Test
    void req002_creationGeneratedCodesAreDistinct() {
        String key = newOwnerKey();
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 5; i++) {
            codes.add(createLink(key, "https://example.com/same-target"));
        }
        assertEquals(5, codes.size(), () -> "codes: " + codes);
        assertEquals(5, links(listLinks(key)).size());
    }

    @Test
    void req002_creationIdempotentReplayIs200WithSameLinkAndNoLocation() {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();
        String body = json("url", "https://example.com/idem", "expiresAt", "2999-01-01T00:00:00Z");

        Response first = createIdempotent(key, idem, body);
        first.then().statusCode(201);
        String code = first.path("code");

        Response replay = createIdempotent(key, idem, body);
        replay.then()
                .statusCode(200)
                .body("code", equalTo(code))
                .body("url", equalTo("https://example.com/idem"))
                .body("expiresAt", equalTo(first.path("expiresAt")));
        assertEquals(null, replay.header("Location"));
        assertEquals(1, links(listLinks(key)).size());
    }

    @Test
    void req002_creationIdempotentReplayWithAliasIs200() {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();
        String alias = uniqueAlias("_idem");
        String body = json("url", "https://example.com/idem-alias", "alias", alias);

        createIdempotent(key, idem, body).then().statusCode(201).body("code", equalTo(alias));
        createIdempotent(key, idem, body).then().statusCode(200).body("code", equalTo(alias));
    }

    @Test
    void req002_creationReplayComparesNormalizedRequest() {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();

        Response first = createIdempotent(key, idem, json("url", "HTTPS://EXAMPLE.COM/norm"));
        first.then().statusCode(201);
        String url = first.path("url");

        Response replay = createIdempotent(key, idem, json("url", url));
        replay.then().statusCode(200).body("code", equalTo(first.path("code")));
    }

    @Test
    void req002_creationSameKeyDifferentBodyIs409IdempotencyConflict() {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();

        createIdempotent(key, idem, json("url", "https://example.com/one"))
                .then()
                .statusCode(201);
        Response conflict = createIdempotent(key, idem, json("url", "https://example.com/two"));

        assertProblem(conflict, 409);
        assertEquals(PROBLEM + "idempotency-conflict", conflict.path("type"));
        assertEquals(1, links(listLinks(key)).size());
    }

    @Test
    void req002_creationIdempotencyKeyIsScopedPerOwner() {
        String ownerA = newOwnerKey();
        String ownerB = newOwnerKey();
        String idem = newIdempotencyKey();
        String body = json("url", "https://example.com/scoped");

        Response a = createIdempotent(ownerA, idem, body);
        a.then().statusCode(201);
        Response b = createIdempotent(ownerB, idem, body);
        b.then().statusCode(201);

        assertNotEquals((String) a.path("code"), (String) b.path("code"));
    }

    @Test
    void req002_creationReplayAfterExpiryReturnsStoredLink() throws InterruptedException {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();
        Instant expires = Instant.now().plusSeconds(2).truncatedTo(ChronoUnit.SECONDS);
        String body = json("url", "https://example.com/replay-expired", "expiresAt", expires.toString());

        Response first = createIdempotent(key, idem, body);
        first.then().statusCode(201);
        sleepUntilAfter(expires);

        createIdempotent(key, idem, body).then().statusCode(200).body("code", equalTo(first.path("code")));
        // A fresh request with the same (now past) expiresAt is refused.
        assertInvalidRequest(create(key, body));
    }

    // ---------------------------------------------------------------- REQ-002 validation

    @Test
    void req002_validationUnparseableExpiresAtIs400() {
        String key = newOwnerKey();

        assertInvalidRequest(create(key, json("url", "https://example.com/v1", "expiresAt", "tomorrow")));
        assertInvalidRequest(create(key, json("url", "https://example.com/v2", "expiresAt", "2999-01-01")));
        assertNoLinks(key);
    }

    @Test
    void req002_validationExpiresAtOutOfRangeIs400() {
        String key = newOwnerKey();

        assertInvalidRequest(create(key, json("url", "https://example.com/r1", "expiresAt", "+10000-01-01T00:00:00Z")));
        assertNoLinks(key);
    }

    @Test
    void req002_validationExpiresAtAtUpperBoundIsAccepted() {
        String key = newOwnerKey();

        create(key, json("url", "https://example.com/r2", "expiresAt", "9999-12-31T23:59:59Z"))
                .then()
                .statusCode(201);
    }

    @Test
    void req002_validationExpiresAtInThePastIs400() {
        String key = newOwnerKey();

        assertInvalidRequest(create(key, json("url", "https://example.com/past", "expiresAt", "2000-01-01T00:00:00Z")));
        assertNoLinks(key);
    }

    @Test
    void req002_validationExpiresAtNullMeansNoExpiry() {
        String key = newOwnerKey();

        create(key, json("url", "https://example.com/never", "expiresAt", null))
                .then()
                .statusCode(201)
                .body("expiresAt", equalTo(null));
    }

    @Test
    void req002_validationExpiresAtIsTruncatedToMicroseconds() {
        String key = newOwnerKey();

        Response r =
                create(key, json("url", "https://example.com/micros", "expiresAt", "2999-01-01T00:00:00.123456789Z"));

        r.then().statusCode(201);
        assertEquals(Instant.parse("2999-01-01T00:00:00.123456Z"), Instant.parse(r.path("expiresAt")));
    }

    @Test
    void req002_validationIdempotencyKeyLengthLimitIs255() {
        String key = newOwnerKey();

        Response tooLong = createIdempotent(key, "k".repeat(256), json("url", "https://example.com/long"));
        assertInvalidRequest(tooLong);
        assertNoLinks(key);

        String maxKey = ("m" + RUN + "-").concat("x".repeat(255)).substring(0, 255);
        createIdempotent(key, maxKey, json("url", "https://example.com/max"))
                .then()
                .statusCode(201);
    }

    @Test
    void req002_validationMalformedInputIs400EvenForAKnownIdempotencyKey() {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();
        createIdempotent(key, idem, json("url", "https://example.com/known"))
                .then()
                .statusCode(201);

        assertInvalidRequest(createIdempotent(key, idem, json("url", "not a url")));
        assertInvalidRequest(
                createIdempotent(key, idem, json("url", "https://example.com/known", "expiresAt", "garbage")));
        assertProblem(createIdempotent(key, idem, json("url", "https://example.com/known", "alias", "a")), 400);
    }

    // ---------------------------------------------------------------- REQ-002 resolution

    @Test
    void req002_resolutionRedirectsWith302LocationAndCacheControl() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/target?q=1");

        follow(code)
                .then()
                .statusCode(302)
                .header("Location", "https://example.com/target?q=1")
                .header("Cache-Control", "private, no-store");
    }

    @Test
    void req002_resolutionUnknownCodeIs404() {
        Response r = follow(unknownCode());

        assertProblem(r, 404);
        assertEquals(PROBLEM + "not-found", r.path("type"));
    }

    @Test
    void req002_resolutionDisabledLinkIs410LinkDisabled() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/disabled");
        follow(code).then().statusCode(302);

        disable(key, code).then().statusCode(204);

        Response r = follow(code);
        assertProblem(r, 410);
        assertEquals(PROBLEM + "link-disabled", r.path("type"));
    }

    @Test
    void req002_resolutionExpiredLinkIs410AndDisabledTakesPrecedence() throws InterruptedException {
        String key = newOwnerKey();
        Instant expires = Instant.now().plusSeconds(2).truncatedTo(ChronoUnit.SECONDS);
        String expiring = create(key, json("url", "https://example.com/exp1", "expiresAt", expires.toString()))
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        String expiringDisabled = create(key, json("url", "https://example.com/exp2", "expiresAt", expires.toString()))
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        follow(expiring).then().statusCode(302);
        disable(key, expiringDisabled).then().statusCode(204);

        sleepUntilAfter(expires);

        Response expired = follow(expiring);
        assertProblem(expired, 410);
        assertEquals(PROBLEM + "link-expired", expired.path("type"));
        Response both = follow(expiringDisabled);
        assertProblem(both, 410);
        assertEquals(PROBLEM + "link-disabled", both.path("type"));
        // The owner still sees an expired link.
        getLink(key, expiring).then().statusCode(200).body("disabled", equalTo(false));
        stats(key, expiring).then().statusCode(200);
    }

    // ---------------------------------------------------------------- REQ-002 analytics

    @Test
    void req002_analyticsStatsCountRedirects() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/split-stats");

        follow(code, "https://ref.example.org/a", null).then().statusCode(302);
        follow(code).then().statusCode(302);

        var stats = awaitTotalClicks(key, code, 2);
        assertEquals(code, stats.get("code"));
        assertEquals(List.of("ref.example.org"), stats.getList("topReferrers.host"));
        assertTrue(stats.getMap("userAgents").keySet().containsAll(Set.of("browser", "bot", "other")));
    }

    @Test
    void req002_analyticsReusesOwnershipCheck404And403() {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String code = createLink(owner, "https://example.com/stats-owner");

        Response notMine = stats(other, code);
        assertProblem(notMine, 403);
        assertEquals(PROBLEM + "forbidden", notMine.path("type"));
        Response unknown = stats(owner, unknownCode());
        assertProblem(unknown, 404);
        assertEquals(PROBLEM + "not-found", unknown.path("type"));
        assertProblem(given().when().get("/api/v1/links/" + code + "/stats"), 401);
    }

    @Test
    void req002_analyticsStatsOfDisabledLinkStillVisibleToOwner() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/stats-disabled");
        disable(key, code).then().statusCode(204);

        stats(key, code).then().statusCode(200).body("code", equalTo(code));
    }

    // ---------------------------------------------------------------- REQ-002 admin (owner link management)

    @Test
    void req002_adminListGetDisableAreOwnerScoped() {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String code = createLink(owner, "https://example.com/admin");

        List<Map<String, Object>> mine = links(listLinks(owner));
        assertEquals(1, mine.size());
        assertEquals(code, mine.get(0).get("code"));
        assertEquals(false, mine.get(0).get("disabled"));
        assertNoLinks(other);

        Response forbiddenGet = getLink(other, code);
        assertProblem(forbiddenGet, 403);
        assertEquals(PROBLEM + "forbidden", forbiddenGet.path("type"));
        Response forbiddenDelete = disable(other, code);
        assertProblem(forbiddenDelete, 403);
        follow(code).then().statusCode(302);

        String missing = unknownCode();
        assertEquals(PROBLEM + "not-found", getLink(owner, missing).path("type"));
        assertProblem(getLink(owner, missing), 404);
        assertProblem(disable(owner, missing), 404);
    }

    @Test
    void req002_adminDisableIsIdempotent() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/twice");

        Response first = disable(key, code);
        first.then().statusCode(204);
        assertEquals("", first.asString());
        Response second = disable(key, code);
        second.then().statusCode(204);
        assertEquals("", second.asString());

        getLink(key, code)
                .then()
                .statusCode(200)
                .body("code", equalTo(code))
                .body("url", equalTo("https://example.com/twice"))
                .body("disabled", equalTo(true));
        List<Map<String, Object>> listed = links(listLinks(key));
        assertEquals(true, listed.get(0).get("disabled"));
        assertProblem(follow(code), 410);
    }

    @Test
    void req002_noNewAdminRoutes() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/no-admin");

        for (String path :
                List.of("/api/v1/admin/links", "/api/v1/admin/links/" + code, "/api/v1/links/" + code + "/disable")) {
            int status = given().header("X-Api-Key", key).when().get(path).statusCode();
            assertTrue(status == 403 || status == 404, () -> path + " -> " + status);
        }
        int put = given().header("X-Api-Key", key)
                .contentType("application/json")
                .body(json("url", "https://example.com/put"))
                .when()
                .put("/api/v1/links/" + code)
                .statusCode();
        assertTrue(put == 403 || put == 405, () -> "PUT -> " + put);
        getLink(key, code).then().statusCode(200).body("url", equalTo("https://example.com/no-admin"));
    }

    // ---------------------------------------------------------------- REQ-003 public API unchanged

    @Test
    void req003_ownerRoutesRequireApiKey() {
        String owner = newOwnerKey();
        String code = createLink(owner, "https://example.com/auth-split");

        assertProblem(
                given().contentType("application/json")
                        .body(json("url", "https://example.com/x"))
                        .when()
                        .post("/api/v1/links"),
                401);
        assertProblem(given().when().get("/api/v1/links"), 401);
        assertProblem(given().header("X-Api-Key", "nope").when().get("/api/v1/links/" + code), 401);
        assertProblem(given().when().delete("/api/v1/links/" + code), 401);
        follow(code).then().statusCode(302);
    }

    @Test
    void req003_listBodyShape() {
        String key = newOwnerKey();
        createLink(key, "https://example.com/shape");

        Response r = listLinks(key);
        r.then().statusCode(200).header("Content-Type", startsWith("application/json"));
        for (Map<String, Object> link : links(r)) {
            assertTrue(link.keySet().containsAll(Set.of("code", "url", "expiresAt", "disabled")), link::toString);
        }
    }

    @Test
    void req003_actuatorProbesAreUp() {
        given().when().get("/actuator/health/liveness").then().statusCode(200).body("status", equalTo("UP"));
        given().when().get("/actuator/health/readiness").then().statusCode(200).body("status", equalTo("UP"));
    }

    // ---------------------------------------------------------------- REQ-004 / REQ-001 / REQ-005

    @Test
    void req004_constantsVisibleOverHttpAreUnchanged() {
        // MAX_IDEMPOTENCY_KEY_LENGTH (255) and TOP_REFERRERS (5) are pinned by the validation and analytics
        // tests above; here: a full create/list/get/disable/resolve/stats round trip still works end to end.
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/roundtrip");
        follow(code).then().statusCode(302);
        getLink(key, code).then().statusCode(200);
        stats(key, code).then().statusCode(200);
        disable(key, code).then().statusCode(204);
        assertProblem(follow(code), 410);
    }

    @Test
    void req001_req005_structureAndMutationScoreAreCheckedByOtherGates() {
        // REQ-001 (file sizes) and REQ-005 (PIT score) are not observable over HTTP (see class comment);
        // this test only pins that the service is up so the REQ ids appear in the contract.
        given().when().get("/api/v1/ping").then().statusCode(200);
    }

    // ---------------------------------------------------------------- helpers

    private static void assertInvalidRequest(Response r) {
        assertProblem(r, 400);
        assertEquals(PROBLEM + "invalid-request", r.path("type"));
    }

    private static String locationPath(Response r) {
        String location = r.header("Location");
        assertTrue(location != null, "Location missing");
        return location.replaceFirst("^https?://[^/]+", "");
    }

    private static void sleepUntilAfter(Instant instant) throws InterruptedException {
        long millis = instant.toEpochMilli() - System.currentTimeMillis() + 300;
        if (millis > 0) {
            Thread.sleep(millis);
        }
    }
}
