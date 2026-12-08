package app.shortlink.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.restassured.response.Response;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

/**
 * AC-4 redirect: REQ-017..REQ-021.
 *
 * <p>REQ-019: the contract cannot advance the injected Clock or seed the database. It creates a link that expires
 * about 3 s later (real time) and polls (at most 5 s) until the redirect answers 410.
 */
class RedirectHttpTest extends ContractTestBase {

    @Test
    void req017_redirectIs302WithLocationAndNoStoreCacheControl() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/target");

        Response r = follow(code);

        r.then().statusCode(302);
        assertEquals("https://example.com/target", r.header("Location"));
        assertEquals("private, no-store", r.header("Cache-Control"));
    }

    @Test
    void req018_unknownCodeIs404() {
        assertProblem(follow("ZZunknownZZ"), 404);
        assertProblem(follow(unknownCode()), 404);
    }

    @Test
    void req019_expiredLinkIs410() throws InterruptedException {
        String key = newOwnerKey();
        Instant expiresAt = Instant.now().plusSeconds(3).truncatedTo(ChronoUnit.MILLIS);
        Response created = create(key, json("url", "https://example.com/expiring", "expiresAt", expiresAt.toString()));
        created.then().statusCode(201);
        String code = created.path("code");
        assertNotNull(code);
        follow(code).then().statusCode(302);

        long deadline = System.nanoTime() + 5_000_000_000L;
        Response r = follow(code);
        while (r.statusCode() == 302 && System.nanoTime() < deadline) {
            Thread.sleep(200);
            r = follow(code);
        }

        assertProblem(r, 410);
    }

    @Test
    void req020_disabledLinkIs410Immediately() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/to-disable");

        disable(key, code).then().statusCode(204);

        assertProblem(follow(code), 410);
    }

    @Test
    void req021_errorsAreProblemDetails() {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String alias = uniqueAlias("pd");
        createAlias(owner, alias, "https://example.com/pd");

        assertProblem(create(owner, "{}"), 400);
        assertProblem(listLinks("wrong-" + RUN), 401);
        assertProblem(getLink(other, alias), 403);
        assertProblem(follow(unknownCode()), 404);
        assertProblem(create(owner, json("url", "https://example.com/pd2", "alias", alias)), 409);
        disable(owner, alias).then().statusCode(204);
        assertProblem(follow(alias), 410);
    }
}
