package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.restassured.path.json.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * AC-6 REQ-031: raw IPs and URL query strings are never stored or logged.
 *
 * <p>Checked over HTTP: the reported referrer is the bare host, and the application output written during a redirect
 * (and the click being stored) contains neither the loopback client IP nor the Referer / request query strings.
 * Not observable here: the click table's columns (no raw IP or query-string column); that is left to persistence
 * tests.
 */
@ExtendWith(OutputCaptureExtension.class)
class ClickPrivacyHttpTest extends ContractTestBase {

    @Test
    void req031_neitherClientIpNorQueryStringsAreStoredOrLogged(CapturedOutput output) throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/privacy");
        String refererMarker = "refsecret" + RUN;
        String requestMarker = "reqsecret" + RUN;
        int logStart = output.getAll().length();

        given().redirects()
                .follow(false)
                .header("Referer", "https://news.example.com/p?token=" + refererMarker)
                .when()
                .get("/" + code + "?utm_source=" + requestMarker)
                .then()
                .statusCode(302);
        JsonPath stats = awaitTotalClicks(key, code, 1);

        List<String> hosts = stats.getList("topReferrers.host");
        assertEquals(List.of("news.example.com"), hosts);
        String logs = output.getAll().substring(logStart);
        assertFalse(logs.contains(refererMarker), "Referer query string was logged");
        assertFalse(logs.contains(requestMarker), "request query string was logged");
        assertFalse(logs.contains("127.0.0.1"), "client IP was logged");
        assertFalse(logs.contains("0:0:0:0:0:0:0:1"), "client IP was logged");
    }
}
