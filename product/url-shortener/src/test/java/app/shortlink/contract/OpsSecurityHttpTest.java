package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * AC-10 ops / security: REQ-040..REQ-042.
 *
 * <p>Not observable over HTTP in this contract: REQ-041 "the api key table holds only SHA-256 hashes" (needs
 * database access). Checked here: bootstrapped keys authenticate exactly, and a case-altered key does not.
 * REQ-042 uses this contract's own bootstrap-keys value (owner:key pairs with per-run names, see
 * ContractTestBase), rather than the literal alice:k1,bob:k2, so reruns on the same database stay independent.
 */
class OpsSecurityHttpTest extends ContractTestBase {

    @Test
    void req040_livenessAndReadinessAreUpWithoutApiKey() {
        given().when().get("/actuator/health/liveness").then().statusCode(200).body("status", equalTo("UP"));
        given().when().get("/actuator/health/readiness").then().statusCode(200).body("status", equalTo("UP"));
    }

    @Test
    void req041_bootstrappedKeyAuthenticatesOnlyWhenExact() {
        String key = newOwnerKey();

        createLink(key, "https://example.com/hashed-key");
        listLinks(key).then().statusCode(200);

        assertProblem(listLinks(key.toUpperCase(Locale.ROOT)), 401);
        assertProblem(listLinks(key + "x"), 401);
    }

    @Test
    void req042_bootstrapKeysMapToTheirOwners() {
        String alice = newOwnerKey();
        String bob = newOwnerKey();

        String aliceCode = createLink(alice, "https://example.com/alice");
        String bobCode = createLink(bob, "https://example.com/bob");

        getLink(alice, aliceCode).then().statusCode(200).body("code", equalTo(aliceCode));
        getLink(bob, bobCode).then().statusCode(200).body("code", equalTo(bobCode));
        assertProblem(getLink(bob, aliceCode), 403);
        assertProblem(getLink(alice, bobCode), 403);
        listLinks(alice).then().statusCode(200).body("links.code", not(hasItem(bobCode)));
    }
}
