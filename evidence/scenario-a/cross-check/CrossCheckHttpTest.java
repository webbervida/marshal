package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Cross-check: the defects Marshal's reviewer proved in trial 4 (each with a failing reproduction), ported
 * to black-box HTTP through the frozen contract's own helpers so that the same tests run unchanged against
 * any implementation of the contract (trial 4 and the single-agent baseline). Ported by the agent operator;
 * the original reproductions are in the trial 4 workspace under src/test/java/app/shortlink/review/.
 *
 * Where the reviewer accepted either a refusal or a correct result, the port accepts both. Defaults are
 * the contract's: public host localhost, default blocked hosts (bit.ly among them).
 */
class CrossCheckHttpTest extends ContractTestBase {

    private static void assertRefused(String url) {
        Response r = create(newOwnerKey(), json("url", url));
        assertEquals(400, r.statusCode(), () -> url + " -> " + r.statusCode() + " " + r.asString());
    }

    /** F1: U+FF0F becomes '/' in IDN conversion, so the stored target's real host is the blocked bit.ly. */
    @Test
    void f01_fullwidthSolidusDoesNotSmuggleBlockedHost() {
        assertRefused("https://bit.ly／.example.com/x");
    }

    /** F1: U+FF20 becomes '@' in IDN conversion, so userinfo appears after the check. */
    @Test
    void f01_fullwidthAtDoesNotSmuggleUserinfo() {
        assertRefused("https://user＠evil.example/x");
    }

    /** F2: browsers percent-decode hosts; %62it.ly is bit.ly. */
    @Test
    void f02_percentEncodedBlockedHostIsRefused() {
        assertRefused("https://%62it.ly/x");
    }

    /** F2: %6Cocalhost is the service's own host. */
    @Test
    void f02_percentEncodedOwnHostIsRefused() {
        assertRefused("http://%6Cocalhost/x");
    }

    /** F3: a non-ASCII path accepted with 201 must redirect to that same target. */
    @Test
    void f03_nonAsciiPathSurvivesInLocation() {
        Response created = create(newOwnerKey(), json("url", "https://example.com/日本"));
        if (created.statusCode() == 400) {
            return; // refusing is a consistent answer
        }
        created.then().statusCode(201);
        String code = created.path("code");
        String stored = created.jsonPath().getString("url");
        Response r = follow(code);
        assertEquals(302, r.statusCode(), r.asString());
        String location = r.header("Location");
        assertNotNull(location, "Location header missing");
        assertEquals(URI.create(stored).toASCIIString(), URI.create(location).toASCIIString());
    }

    /** F4: if 'error' is accepted as an alias, GET /error must redirect to it. */
    @Test
    void f04_acceptedAliasErrorRedirects() {
        Response created = create(newOwnerKey(), json("url", "https://example.com/e", "alias", "error"));
        if (created.statusCode() == 400) {
            return; // refusing the alias avoids the shadowing
        }
        assertTrue(created.statusCode() == 201 || created.statusCode() == 409, created.asString());
        Response r = follow("error");
        assertEquals(302, r.statusCode(), r.asString());
    }

    /** F5: an expiresAt that parses but is far beyond any storable range is a client error, not a 5xx. */
    @Test
    void f05_expiresAtBeyondOffsetDateTimeRangeIsNotA5xx() {
        Response r = create(newOwnerKey(), json("url", "https://example.com/r", "expiresAt", "+1000000000-12-31T23:59:59Z"));
        assertTrue(r.statusCode() == 201 || r.statusCode() == 400, r.statusCode() + " " + r.asString());
    }

    @Test
    void f05_expiresAtBeyondDatabaseRangeIsNotA5xx() {
        Response r = create(newOwnerKey(), json("url", "https://example.com/r", "expiresAt", "+300000-01-01T00:00:00Z"));
        assertTrue(r.statusCode() == 201 || r.statusCode() == 400, r.statusCode() + " " + r.asString());
    }

    /** F6: an identical replay after the link's expiresAt has passed returns 200 with the same link. */
    @Test
    void f06_replayAfterExpiryStillReturnsTheLink() throws InterruptedException {
        String owner = newOwnerKey();
        String idem = newIdempotencyKey();
        Instant expiresAt = Instant.now().plus(3, ChronoUnit.SECONDS).truncatedTo(ChronoUnit.SECONDS);
        String body = json("url", "https://example.com/i", "expiresAt", expiresAt.toString());
        Response first = createIdempotent(owner, idem, body);
        first.then().statusCode(201);
        Thread.sleep(3500);
        Response replay = createIdempotent(owner, idem, body);
        assertEquals(200, replay.statusCode(), replay.asString());
        assertEquals(first.jsonPath().getString("code"), replay.jsonPath().getString("code"));
    }

    /** F7: a Referer with an unescaped '|' in the query (browsers send it) still records the host. */
    @Test
    void f07_refererHostKeptWithUnescapedPipe() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/pipe");
        follow(code, "https://news.example.com/a?ids=1|2", null).then().statusCode(302);
        JsonPath stats = awaitTotalClicks(key, code, 1);
        List<Map<String, Object>> referrers = stats.getList("topReferrers");
        assertEquals(1, referrers.size(), () -> "topReferrers: " + referrers);
        assertEquals("news.example.com", referrers.get(0).get("host"));
    }

    /** F8: a replay shows the same expiresAt as the original 201. */
    @Test
    void f08_replayShowsTheSameExpiresAt() {
        String owner = newOwnerKey();
        String idem = newIdempotencyKey();
        String body = json("url", "https://example.com/p", "expiresAt", "2099-01-01T00:00:00.123456789Z");
        Response first = createIdempotent(owner, idem, body);
        first.then().statusCode(201);
        Response replay = createIdempotent(owner, idem, body);
        replay.then().statusCode(200);
        assertEquals(first.jsonPath().getString("expiresAt"), replay.jsonPath().getString("expiresAt"));
    }

    /** F14: a request rejected by the container (';' in the path) stays a 400 problem, never a redirect. */
    @Test
    void f14_rejectedRequestKeepsItsStatus() {
        Response r = given().urlEncodingEnabled(false).redirects().follow(false).when().get("/abc;x=1");
        assertEquals(400, r.statusCode(), "Location: " + r.header("Location") + " body: " + r.asString());
    }

    /** F15: faß.de is xn--fa-hia.de for browsers; refusing or converting correctly are both fine. */
    @Test
    void f15_sharpSHostIsNotRetargeted() {
        Response r = create(newOwnerKey(), json("url", "https://faß.de/x"));
        if (r.statusCode() == 400) {
            return;
        }
        r.then().statusCode(201);
        assertEquals("https://xn--fa-hia.de/x", r.jsonPath().getString("url"));
    }

    /** F18-class (reviewer's ErrorAcceptHeader repro): an unknown code is a 404 problem whatever Accept says. */
    @Test
    void fAccept_unknownCodeWithImageAcceptIsAProblem404() {
        Response r = given().header("Accept", "image/png").redirects().follow(false).when().get("/" + unknownCode());
        assertEquals(404, r.statusCode(), r.asString());
        assertTrue(String.valueOf(r.contentType()).startsWith("application/problem+json"), r.contentType());
    }

    /** F19: a port above 65535 is not a usable absolute url and is refused. */
    @Test
    void f19_portAboveRangeIsRefused() {
        assertRefused("https://example.com:99999999/x");
    }
}
