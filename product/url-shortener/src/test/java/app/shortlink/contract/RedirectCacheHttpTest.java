package app.shortlink.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

/**
 * AC-8 cache / resilience: REQ-036..REQ-037.
 *
 * <p>Not observable over HTTP in this contract: REQ-036 "keeps working for cached codes while the database is
 * down" (the contract cannot stop the database) and the 30 s TTL expiry (needs a controllable Clock/ticker). Only
 * repeated redirects of a cached code answering the same 302 are checked here.
 */
class RedirectCacheHttpTest extends ContractTestBase {

    @Test
    void req036_repeatedRedirectsOfACachedCodeAnswerTheSame302() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/cached");

        Response first = follow(code);
        Response second = follow(code);

        first.then().statusCode(302);
        second.then().statusCode(302);
        assertEquals("https://example.com/cached", first.header("Location"));
        assertEquals(first.header("Location"), second.header("Location"));
        assertEquals("private, no-store", second.header("Cache-Control"));
    }

    @Test
    void req037_disablingEvictsTheCachedRedirect() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/evict");
        follow(code).then().statusCode(302);
        follow(code).then().statusCode(302);

        disable(key, code).then().statusCode(204);

        assertProblem(follow(code), 410);
    }
}
