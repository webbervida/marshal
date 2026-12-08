package app.shortlink.api;

import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;

import app.shortlink.support.HttpTestBase;
import io.restassured.RestAssured;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Host blocklist with an overridden public host, and alias rules, over real HTTP and Postgres. */
@TestPropertySource(properties = {"shortlink.public-host=sho.rt", "shortlink.blocked-hosts=bit.ly,short.example"})
class AliasAndHostHttpTest extends HttpTestBase {

    @Test
    void refusesConfiguredPublicHostAndBlockedHostsWithSubdomains() {
        String key = newOwnerKey();

        for (String url : new String[] {
            "https://sho.rt/abc",
            "https://WWW.Sho.Rt/abc",
            "https://bit.ly/x",
            "https://a.bit.ly/x",
            "https://short.example/x",
            "https://deep.sub.short.example/x"
        }) {
            post(key, "{\"url\":\"" + url + "\"}")
                    .then()
                    .statusCode(400)
                    .contentType(startsWith("application/problem+json"))
                    .body("status", equalTo(400));
        }
        get(key, "/api/v1/links").then().statusCode(200).body("links", hasSize(0));
    }

    @Test
    void allowsHostsOutsideTheConfiguredLists() {
        String key = newOwnerKey();

        post(key, "{\"url\":\"http://localhost/x\"}").then().statusCode(201);
        post(key, "{\"url\":\"https://notsho.rt/x\"}").then().statusCode(201);
        post(key, "{\"url\":\"https://tinyurl.com/x\"}").then().statusCode(201);
    }

    @Test
    void aliasRulesAndDuplicates() {
        String key = newOwnerKey();
        String other = newOwnerKey();
        String alias = "Al" + RUN;

        post(key, "{\"url\":\"https://example.org/1\",\"alias\":\"" + alias + "\"}")
                .then()
                .statusCode(201)
                .body("code", equalTo(alias));
        post(key, "{\"url\":\"https://example.org/2\",\"alias\":\"" + alias.toLowerCase(java.util.Locale.ROOT) + "\"}")
                .then()
                .statusCode(201);
        post(other, "{\"url\":\"https://example.org/3\",\"alias\":\"" + alias + "\"}")
                .then()
                .statusCode(409)
                .contentType(startsWith("application/problem+json"))
                .body("type", equalTo("urn:shortlink:problem:alias-taken"));

        for (String bad : new String[] {"ab", "a".repeat(33), "a b!", "Assets", "API"}) {
            post(other, "{\"url\":\"https://example.org/4\",\"alias\":\"" + bad + "\"}")
                    .then()
                    .statusCode(400)
                    .contentType(startsWith("application/problem+json"));
        }
        get(other, "/api/v1/links").then().statusCode(200).body("links", hasSize(0));

        RestAssured.given()
                .redirects()
                .follow(false)
                .get("/" + alias)
                .then()
                .statusCode(302)
                .header("Location", "https://example.org/1");
    }
}
