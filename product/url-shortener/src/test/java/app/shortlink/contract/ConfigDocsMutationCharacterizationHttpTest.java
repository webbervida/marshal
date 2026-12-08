package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * URL-304 characterization contract (README config docs aligned with application.yml, domain mutation score
 * raised by tests only, zero production-code change). Pins today's observable HTTP behaviour that follows from
 * the application.yml values and from the domain package, so the change is held to keeping it green. Runs with
 * application.yml defaults (only the contract's bootstrap keys are set).
 *
 * <p>Not observable over HTTP, left to other gates:
 *
 * <ul>
 *   <li>REQ-001 / REQ-002 / REQ-003: the README '## Configuration' rows themselves (presence, uniqueness, absence
 *       of shortlink.cache.enabled, documented values) are a file check. Checked here: the yml values that are
 *       observable over HTTP still apply (actuator exposure and probes, public-host, blocked-hosts, campaigns flag
 *       off, 60 creations per minute, problem details).
 *   <li>REQ-003: shortlink.cache.redirect-ttl (30s), shortlink.cache.max-size (100000), shortlink.clicks.batch-size
 *       (500), queue-capacity and flush-interval cannot be pinned black-box without timing/load tests.
 *   <li>REQ-004: PIT mutation score of app.shortlink.domain.* rises by >= 2 points (PIT report vs baseline).
 *   <li>REQ-005: new tests kill baseline survivors; mvn verify green (PIT report, build gate). Checked here: the
 *       domain behaviour reachable over HTTP (alias policy, url policy, user-agent and referrer classification,
 *       expiry validation) is unchanged.
 *   <li>REQ-006: src/test/resources/equivalent-mutants.md exists with one-line reasons (file check).
 *   <li>REQ-007: src/main/** and api/openapi.yaml byte-identical (diff). Checked here: the public routes still
 *       answer as the OpenAPI document describes.
 * </ul>
 */
class ConfigDocsMutationCharacterizationHttpTest extends ContractTestBase {

    private static final String PROBLEM = "urn:shortlink:problem:";

    // ---------------------------------------------------------------- REQ-001: yml properties in effect

    @Test
    void req001_actuatorExposureAndProbesFromYmlAreServed() {
        given().when().get("/actuator/health/liveness").then().statusCode(200).body("status", equalTo("UP"));
        given().when().get("/actuator/health/readiness").then().statusCode(200).body("status", equalTo("UP"));
        given().when().get("/actuator/metrics/shortlink.clicks.dropped").then().statusCode(200);
        given().when().get("/actuator/prometheus").then().statusCode(200);
    }

    @Test
    void req001_publicHostAndBlockedHostsFromYmlAreApplied() {
        String key = newOwnerKey();

        assertProblem(create(key, json("url", "http://localhost/x")), 400);
        for (String host : List.of("bit.ly", "tinyurl.com", "t.co", "goo.gl", "ow.ly")) {
            assertProblem(create(key, json("url", "https://" + host + "/x")), 400);
        }
        assertNoLinks(key);
        create(key, json("url", "https://example.com/allowed")).then().statusCode(201);
    }

    // ---------------------------------------------------------------- REQ-002: no undocumented behaviour

    @Test
    void req002_campaignsFeatureIsOffByDefault() {
        String key = newOwnerKey();

        assertProblem(create(key, json("url", "https://example.com/camp", "campaign", "c" + RUN)), 400);
        assertNoLinks(key);

        Response stats = given().header("X-Api-Key", key).when().get("/api/v1/campaigns/c" + RUN + "/stats");
        assertProblem(stats, 404);
        assertEquals(PROBLEM + "not-found", stats.path("type"));
    }

    @Test
    void req002_createdLinkHasNoCampaignPropertyWhenFlagIsOff() {
        String key = newOwnerKey();

        Response r = create(key, json("url", "https://example.com/no-campaign"));
        r.then().statusCode(201);
        assertTrue(!root(r).containsKey("campaign"), () -> "body: " + r.asString());
    }

    // ---------------------------------------------------------------- REQ-003: yml values in effect

    @Test
    void req003_rateLimitIsSixtyCreationsPerMinute() {
        String key = newOwnerKey();
        for (int i = 0; i < 60; i++) {
            create(key, json("url", "https://example.com/cfg-rl/" + i)).then().statusCode(201);
        }

        Response over = create(key, json("url", "https://example.com/cfg-rl/over"));

        assertProblem(over, 429);
        String retryAfter = over.header("Retry-After");
        assertTrue(retryAfter != null && retryAfter.matches("^\\d+$"), () -> "Retry-After: " + retryAfter);
        int seconds = Integer.parseInt(retryAfter);
        assertTrue(seconds >= 1 && seconds <= 60, () -> "Retry-After: " + seconds);
    }

    @Test
    void req003_problemDetailsAreReturnedForErrors() {
        Response unknown = follow(unknownCode());
        assertProblem(unknown, 404);
        assertEquals(PROBLEM + "not-found", unknown.path("type"));

        Response unauthenticated = given().when().get("/api/v1/links");
        assertProblem(unauthenticated, 401);
    }

    // ---------------------------------------------------------------- REQ-004..REQ-006: domain behaviour unchanged

    @Test
    void req004_aliasPolicyIsUnchanged() {
        String key = newOwnerKey();

        for (String reserved : List.of("api", "admin", "actuator", "health", "static", "assets", "Admin", "API")) {
            assertProblem(create(key, json("url", "https://example.com/reserved", "alias", reserved)), 400);
        }
        assertProblem(create(key, json("url", "https://example.com/short", "alias", "ab")), 400);
        assertProblem(create(key, json("url", "https://example.com/long", "alias", uniqueAliasOfLength(33))), 400);
        assertProblem(create(key, json("url", "https://example.com/chars", "alias", uniqueAlias("a.b"))), 400);
        assertNoLinks(key);

        String alias = uniqueAliasOfLength(32);
        createAlias(key, alias, "https://example.com/alias-ok");
        follow(alias).then().statusCode(302).header("Location", "https://example.com/alias-ok");
    }

    @Test
    void req004_urlPolicyIsUnchanged() {
        String key = newOwnerKey();

        for (String url : List.of(
                "ftp://example.com/x",
                "/relative",
                "https://user:pass@example.com/",
                "https://www.bit.ly/x",
                "http://sub.localhost/x")) {
            assertProblem(create(key, json("url", url)), 400);
        }
        assertNoLinks(key);

        create(key, json("url", "https://bücher.example/x"))
                .then()
                .statusCode(201)
                .body("url", equalTo("https://xn--bcher-kva.example/x"));
        create(key, json("url", "https://notbit.ly/x")).then().statusCode(201);
    }

    @Test
    void req005_userAgentAndReferrerClassificationIsUnchanged() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/ua-classes");

        follow(code, "https://ref.example.org/a", "Googlebot/2.1 (+http://www.google.com/bot.html)")
                .then()
                .statusCode(302);
        follow(
                        code,
                        "https://ref.example.org/b",
                        "Mozilla/5.0 (X11; Linux x86_64; rv:120.0) Gecko/20100101 Firefox/120.0")
                .then()
                .statusCode(302);
        follow(code, null, "curl/8.0").then().statusCode(302);

        JsonPath stats = awaitTotalClicks(key, code, 3);
        assertEquals(code, stats.get("code"));
        assertEquals(1L, asLong(stats.get("userAgents.bot")));
        assertEquals(1L, asLong(stats.get("userAgents.browser")));
        assertEquals(1L, asLong(stats.get("userAgents.other")));
        List<Map<String, Object>> referrers = stats.getList("topReferrers");
        assertEquals(1, referrers.size(), () -> "topReferrers: " + referrers);
        assertEquals("ref.example.org", referrers.get(0).get("host"));
        assertEquals(2L, asLong(referrers.get(0).get("clicks")));
        assertEquals(1, stats.getList("clicksByDay").size());
        assertEquals(3L, asLong(stats.get("clicksByDay[0].clicks")));
        assertTrue(((String) stats.get("clicksByDay[0].date")).matches("^\\d{4}-\\d{2}-\\d{2}$"));
        assertEquals(1, stats.getList("uniqueVisitorsByDay").size());
    }

    @Test
    void req006_expiryValidationIsUnchanged() {
        String key = newOwnerKey();

        assertProblem(create(key, json("url", "https://example.com/e1", "expiresAt", "2000-01-01T00:00:00Z")), 400);
        assertProblem(create(key, json("url", "https://example.com/e2", "expiresAt", "tomorrow")), 400);
        assertNoLinks(key);

        create(key, json("url", "https://example.com/e3", "expiresAt", "2999-01-01T00:00:00Z"))
                .then()
                .statusCode(201)
                .body("expiresAt", startsWith("2999-01-01T00:00"));
    }

    // ---------------------------------------------------------------- REQ-007: public API unchanged

    @Test
    void req007_publicRoutesAnswerAsDocumented() {
        String key = newOwnerKey();
        String other = newOwnerKey();

        given().when().get("/api/v1/ping").then().statusCode(200).body("status", equalTo("ok"));

        Response created = create(key, json("url", "https://example.com/api-unchanged"));
        created.then()
                .statusCode(201)
                .header("Content-Type", startsWith("application/json"))
                .body("url", equalTo("https://example.com/api-unchanged"))
                .body("expiresAt", equalTo(null));
        String code = created.path("code");
        String location = created.header("Location");
        assertTrue(location != null && location.endsWith("/api/v1/links/" + code), () -> "Location: " + location);

        getLink(key, code).then().statusCode(200).body("code", equalTo(code)).body("disabled", equalTo(false));
        List<Map<String, Object>> mine = links(listLinks(key));
        assertEquals(1, mine.size());
        assertEquals(code, mine.get(0).get("code"));
        assertProblem(getLink(other, code), 403);
        stats(key, code).then().statusCode(200).body("code", equalTo(code)).body("totalClicks", equalTo(0));

        follow(code)
                .then()
                .statusCode(302)
                .header("Location", "https://example.com/api-unchanged")
                .header("Cache-Control", "private, no-store");

        Response deleted = disable(key, code);
        deleted.then().statusCode(204);
        assertEquals("", deleted.asString());
        disable(key, code).then().statusCode(204);
        Response gone = follow(code);
        assertProblem(gone, 410);
        assertEquals(PROBLEM + "link-disabled", gone.path("type"));
        getLink(key, code).then().statusCode(200).body("disabled", equalTo(true));
    }

    @Test
    void req007_idempotencyContractIsUnchanged() {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();
        String body = json("url", "https://example.com/idem-unchanged");

        Response first = createIdempotent(key, idem, body);
        first.then().statusCode(201);
        Response replay = createIdempotent(key, idem, body);
        replay.then().statusCode(200).body("code", equalTo(first.path("code")));
        assertNull(replay.header("Location"));

        Response conflict = createIdempotent(key, idem, json("url", "https://example.com/idem-other"));
        assertProblem(conflict, 409);
        assertEquals(PROBLEM + "idempotency-conflict", conflict.path("type"));
    }
}
