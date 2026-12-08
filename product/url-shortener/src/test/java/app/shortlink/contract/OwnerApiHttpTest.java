package app.shortlink.contract;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.response.Response;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** AC-5 owner API: REQ-022..REQ-027. */
class OwnerApiHttpTest extends ContractTestBase {

    @Test
    void req022_listShowsOnlyTheCallersLinksWithAllFields() {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String mine1 = createLink(owner, "https://example.com/mine1");
        String mine2 = createLink(owner, "https://example.com/mine2");
        String theirs = createLink(other, "https://example.com/theirs");

        List<Map<String, Object>> links = links(listLinks(owner));

        Set<Object> codes = new HashSet<>();
        for (Map<String, Object> link : links) {
            for (String field : List.of("code", "url", "expiresAt", "disabled")) {
                assertTrue(link.containsKey(field), () -> "missing " + field + " in " + link);
            }
            codes.add(link.get("code"));
        }
        assertEquals(Set.of(mine1, mine2), codes);
        assertFalse(codes.contains(theirs));
    }

    @Test
    void req023_getReturnsTheCallersLinkAndItsDisabledFlag() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/details");

        Response before = getLink(key, code);
        before.then()
                .statusCode(200)
                .body("code", equalTo(code))
                .body("url", equalTo("https://example.com/details"))
                .body("disabled", equalTo(false));
        assertTrue(root(before).containsKey("expiresAt"));

        disable(key, code).then().statusCode(204);

        getLink(key, code).then().statusCode(200).body("code", equalTo(code)).body("disabled", equalTo(true));
    }

    @Test
    void req024_deleteDisablesWith204AndEmptyBody() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/delete");

        Response r = disable(key, code);

        r.then().statusCode(204);
        assertEquals("", r.asString());
        getLink(key, code).then().statusCode(200).body("disabled", equalTo(true));
    }

    @Test
    void req025_anotherOwnersLinkIs403() {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String code = createLink(owner, "https://example.com/private");

        assertProblem(getLink(other, code), 403);
        assertProblem(disable(other, code), 403);
        assertProblem(stats(other, code), 403);

        follow(code).then().statusCode(302);
        getLink(owner, code).then().statusCode(200).body("disabled", equalTo(false));
    }

    @Test
    void req026_unknownCodeIs404AfterAuthentication() {
        String key = newOwnerKey();
        String code = unknownCode();

        assertProblem(getLink(key, code), 404);
        assertProblem(disable(key, code), 404);
        assertProblem(stats(key, code), 404);

        assertProblem(given().when().get("/api/v1/links/" + code), 401);
        assertProblem(given().when().delete("/api/v1/links/" + code), 401);
        assertProblem(given().when().get("/api/v1/links/" + code + "/stats"), 401);
    }

    @Test
    void req027_missingApiKeyIs401() {
        String owner = newOwnerKey();
        String code = createLink(owner, "https://example.com/auth");

        for (Response r : allOwnerRequests(code, spec -> spec)) {
            assertProblem(r, 401);
        }
    }

    @Test
    void req027_invalidApiKeyIs401() {
        String owner = newOwnerKey();
        String code = createLink(owner, "https://example.com/auth-wrong");

        for (Response r : allOwnerRequests(code, spec -> spec.header("X-Api-Key", "wrong"))) {
            assertProblem(r, 401);
        }
    }

    private static List<Response> allOwnerRequests(
            String code,
            Function<
                            io.restassured.specification.RequestSpecification,
                            io.restassured.specification.RequestSpecification>
                    auth) {
        return List.of(
                auth.apply(given())
                        .contentType("application/json")
                        .body(json("url", "https://example.com/unauth"))
                        .when()
                        .post("/api/v1/links"),
                auth.apply(given()).when().get("/api/v1/links"),
                auth.apply(given()).when().get("/api/v1/links/" + code),
                auth.apply(given()).when().delete("/api/v1/links/" + code),
                auth.apply(given()).when().get("/api/v1/links/" + code + "/stats"));
    }
}
