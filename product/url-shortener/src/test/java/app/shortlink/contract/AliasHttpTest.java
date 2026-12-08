package app.shortlink.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.restassured.response.Response;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * AC-3 alias: REQ-013..REQ-016.
 *
 * <p>The database persists between runs, so the 3-character alias is random and retried on 409 (taken by an
 * earlier run); every other alias carries the per-run id.
 */
class AliasHttpTest extends ContractTestBase {

    @Test
    void req013_aliasOf3CharsIsAccepted() {
        String key = newOwnerKey();
        String alias = null;
        Response r = null;
        for (int attempt = 0; attempt < 10; attempt++) {
            String candidate = randomAlphanumeric(3);
            if (RESERVED.contains(candidate.toLowerCase(Locale.ROOT))) {
                continue;
            }
            alias = candidate;
            r = create(key, json("url", "https://example.com/three", "alias", candidate));
            if (r.statusCode() != 409) {
                break;
            }
        }

        assertNotNull(r);
        r.then().statusCode(201);
        assertEquals(alias, r.path("code"));
    }

    @Test
    void req013_aliasOf32CharsIsAccepted() {
        String key = newOwnerKey();
        String alias = uniqueAliasOfLength(32);

        createAlias(key, alias, "https://example.com/thirtytwo");
    }

    @Test
    void req013_aliasWithWrongLengthOrCharactersIs400() {
        String key = newOwnerKey();

        for (String alias : List.of("ab", uniqueAliasOfLength(33), "a b!")) {
            assertProblem(create(key, json("url", "https://example.com/bad-alias", "alias", alias)), 400);
        }
        assertNoLinks(key);
    }

    @Test
    void req014_aliasIsCaseSensitive() {
        String key = newOwnerKey();
        String upper = uniqueAlias("MyLink1");
        String lower = upper.toLowerCase(Locale.ROOT);
        assertNotEquals(upper, lower);

        createAlias(key, upper, "https://example.com/upper");
        createAlias(key, lower, "https://example.com/lower");

        Response toUpper = follow(upper);
        toUpper.then().statusCode(302);
        assertEquals("https://example.com/upper", toUpper.header("Location"));
        Response toLower = follow(lower);
        toLower.then().statusCode(302);
        assertEquals("https://example.com/lower", toLower.header("Location"));
    }

    @Test
    void req015_reservedAliasesAre400NotConflict() {
        String key = newOwnerKey();

        for (String alias : List.of("api", "admin", "actuator", "health", "static", "assets", "ADMIN", "Health")) {
            assertProblem(create(key, json("url", "https://example.com/reserved", "alias", alias)), 400);
        }
        assertNoLinks(key);
    }

    @Test
    void req016_duplicateAliasIs409ForAnyOwner() {
        String ownerA = newOwnerKey();
        String ownerB = newOwnerKey();
        String alias = uniqueAlias("dup");

        createAlias(ownerA, alias, "https://example.com/first");

        assertProblem(create(ownerA, json("url", "https://example.com/second", "alias", alias)), 409);
        assertProblem(create(ownerB, json("url", "https://example.com/third", "alias", alias)), 409);
        assertNoLinks(ownerB);
        Response redirect = follow(alias);
        redirect.then().statusCode(302);
        assertEquals("https://example.com/first", redirect.header("Location"));
    }
}
