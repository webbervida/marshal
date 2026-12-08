package app.shortlink.contract;

import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.response.Response;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * AC-1 creation: REQ-001..REQ-006.
 *
 * <p>Not observable over HTTP: REQ-003 "generated from SecureRandom, retried on collision" (only the code format
 * and that many generated codes are distinct and all succeed are checked). REQ-002 "now" comes from the injected
 * Clock, which the contract cannot replace, so it uses the real time with a margin.
 */
class CreateLinkHttpTest extends ContractTestBase {

    @Test
    void req001_createAnswers201WithCodeUrlAndNullExpiresAt() {
        String key = newOwnerKey();

        Response r = create(key, json("url", "https://example.com/a"));

        r.then().statusCode(201).body("url", equalTo("https://example.com/a"));
        Map<String, Object> body = root(r);
        assertNotNull(body.get("code"), "code");
        assertTrue(body.containsKey("url"), "url");
        assertTrue(body.containsKey("expiresAt"), "expiresAt must be present (as null)");
        assertNull(body.get("expiresAt"), "expiresAt must be null when not set");
    }

    @Test
    void req001_createdLinkIsOwnedByTheCaller() {
        String owner = newOwnerKey();
        String other = newOwnerKey();

        String code = createLink(owner, "https://example.com/owned");

        listLinks(owner).then().statusCode(200).body("links.code", hasItem(code));
        listLinks(other).then().statusCode(200).body("links.code", not(hasItem(code)));
        assertProblem(getLink(other, code), 403);
    }

    @Test
    void req002_expiresAtIsAcceptedAndEchoed() {
        String key = newOwnerKey();

        Response r = create(key, json("url", "https://example.com/exp", "expiresAt", "2027-12-31T23:59:59Z"));

        r.then().statusCode(201);
        String expiresAt = r.path("expiresAt");
        assertNotNull(expiresAt);
        assertEquals(Instant.parse("2027-12-31T23:59:59Z"), Instant.parse(expiresAt));
    }

    @Test
    void req002_malformedExpiresAtIs400AndCreatesNothing() {
        String key = newOwnerKey();
        String alias = uniqueAlias("badexp");

        Response r = create(key, json("url", "https://example.com/x", "alias", alias, "expiresAt", "not-a-date"));

        assertProblem(r, 400);
        assertProblem(getLink(key, alias), 404);
        assertNoLinks(key);
    }

    @Test
    void req002_expiresAtInThePastIs400AndCreatesNothing() {
        String key = newOwnerKey();
        String alias1 = uniqueAlias("past1");
        String alias2 = uniqueAlias("past2");
        String justBefore =
                Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MILLIS).toString();

        assertProblem(create(key, json("url", "https://example.com/p", "alias", alias1, "expiresAt", justBefore)), 400);
        assertProblem(
                create(key, json("url", "https://example.com/p", "alias", alias2, "expiresAt", "2020-01-01T00:00:00Z")),
                400);

        assertProblem(getLink(key, alias1), 404);
        assertProblem(getLink(key, alias2), 404);
        assertNoLinks(key);
    }

    @Test
    void req003_generatedCodeIsSevenAlphanumerics() {
        String key = newOwnerKey();

        String code = createLink(key, "https://example.com/gen");

        assertTrue(code.matches("^[A-Za-z0-9]{7}$"), () -> "code was " + code);
    }

    @Test
    void req003_manyGeneratedCodesAreDistinctAndAllSucceed() {
        String key = newOwnerKey();
        Set<String> codes = new HashSet<>();

        for (int i = 0; i < 25; i++) {
            String code = createLink(key, "https://example.com/many/" + i);
            assertTrue(code.matches("^[A-Za-z0-9]{7}$"), () -> "code was " + code);
            codes.add(code);
        }

        assertEquals(25, codes.size(), "codes must be distinct");
    }

    @Test
    void req004_sameIdempotencyKeyAndBodyReplaysWith200() {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();
        String body = json("url", "https://example.com/idem");

        Response first = createIdempotent(key, idem, body);
        first.then().statusCode(201);
        Response second = createIdempotent(key, idem, body);
        second.then().statusCode(200);

        String code = first.path("code");
        assertNotNull(code);
        assertEquals(code, second.path("code"));
        assertEquals("https://example.com/idem", second.path("url"));
        assertEquals(1, links(listLinks(key)).size(), "replay must not create a second link");
    }

    @Test
    void req005_sameIdempotencyKeyWithDifferentBodyIs409() {
        String key = newOwnerKey();
        String idem = newIdempotencyKey();

        createIdempotent(key, idem, json("url", "https://example.com/body-a"))
                .then()
                .statusCode(201);
        Response r = createIdempotent(key, idem, json("url", "https://example.com/body-b"));

        assertProblem(r, 409);
        assertEquals(1, links(listLinks(key)).size());
    }

    @Test
    void req006_idempotencyKeyIsScopedPerOwner() {
        String ownerA = newOwnerKey();
        String ownerB = newOwnerKey();
        String idem = newIdempotencyKey();
        String body = json("url", "https://example.com/scoped");

        Response a = createIdempotent(ownerA, idem, body);
        Response b = createIdempotent(ownerB, idem, body);

        a.then().statusCode(201);
        b.then().statusCode(201);
        String codeA = a.path("code");
        String codeB = b.path("code");
        assertNotEquals(codeA, codeB);
    }
}
