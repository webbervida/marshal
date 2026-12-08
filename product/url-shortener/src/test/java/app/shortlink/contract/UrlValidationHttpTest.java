package app.shortlink.contract;

import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.restassured.response.Response;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * AC-2 url validation: REQ-007..REQ-012 with default properties (public host localhost, default blocked hosts).
 * The shortlink.public-host override is in {@link PublicHostOverrideHttpTest}.
 */
class UrlValidationHttpTest extends ContractTestBase {

    @Test
    void req007_missingUrlIs400() {
        String key = newOwnerKey();

        assertProblem(create(key, "{}"), 400);
        assertNoLinks(key);
    }

    @Test
    void req007_nonHttpOrRelativeUrlIs400() {
        String key = newOwnerKey();

        for (String url : List.of("ftp://example.com/x", "javascript:alert(1)", "/path")) {
            Response r = create(key, json("url", url));
            assertProblem(r, 400);
        }
        assertNoLinks(key);
    }

    @Test
    void req008_urlOf2048CharsIsAccepted() {
        String key = newOwnerKey();
        String url = "https://example.com/" + "a".repeat(2048 - "https://example.com/".length());
        assertEquals(2048, url.length());

        create(key, json("url", url)).then().statusCode(201).body("url", equalTo(url));
    }

    @Test
    void req008_urlOf2049CharsIs400() {
        String key = newOwnerKey();
        String url = "https://example.com/" + "a".repeat(2049 - "https://example.com/".length());
        assertEquals(2049, url.length());

        assertProblem(create(key, json("url", url)), 400);
        assertNoLinks(key);
    }

    @Test
    void req009_urlWithUserinfoIs400() {
        String key = newOwnerKey();

        assertProblem(create(key, json("url", "https://user:pass@example.com/")), 400);
        assertProblem(create(key, json("url", "https://user@example.com/")), 400);
        assertNoLinks(key);
    }

    @Test
    void req010_hostIsConvertedToPunycodeEverywhere() {
        String key = newOwnerKey();
        String normalized = "https://xn--bcher-kva.example/x";

        Response created = create(key, json("url", "https://bücher.example/x"));
        created.then().statusCode(201).body("url", equalTo(normalized));
        String code = created.path("code");
        assertNotNull(code);

        getLink(key, code).then().statusCode(200).body("url", equalTo(normalized));

        String listed = null;
        for (Map<String, Object> link : links(listLinks(key))) {
            if (code.equals(link.get("code"))) {
                listed = (String) link.get("url");
            }
        }
        assertEquals(normalized, listed, "url in list");

        Response redirect = follow(code);
        redirect.then().statusCode(302);
        String location = redirect.header("Location");
        assertNotNull(location);
        assertEquals("xn--bcher-kva.example", URI.create(location).getHost());
    }

    @Test
    void req011_ownHostAndSubdomainsAreRefusedByDefault() {
        String key = newOwnerKey();

        assertProblem(create(key, json("url", "http://localhost/x")), 400);
        assertProblem(create(key, json("url", "http://sub.localhost/x")), 400);
        assertNoLinks(key);
    }

    @Test
    void req012_knownShortenersAreRefused() {
        String key = newOwnerKey();

        for (String url : List.of(
                "https://bit.ly/x",
                "https://tinyurl.com/x",
                "https://t.co/x",
                "https://goo.gl/x",
                "https://ow.ly/x",
                "https://www.bit.ly/x",
                "https://BIT.LY/x")) {
            assertProblem(create(key, json("url", url)), 400);
        }
        assertNoLinks(key);
    }

    @Test
    void req012_blockedHostMatchesOnLabelBoundaryOnly() {
        String key = newOwnerKey();

        create(key, json("url", "https://notbit.ly/x")).then().statusCode(201);
    }
}
