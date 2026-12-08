package app.shortlink.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import app.shortlink.support.HttpTestBase;
import io.restassured.response.Response;
import java.util.function.BiFunction;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Owner API access rules for GET, DELETE and stats: 401 before anything else, then 404, then 403. */
class OwnershipHttpTest extends HttpTestBase {

    private static String newLink(String key) {
        return post(key, "{\"url\":\"https://example.org/owned\"}")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
    }

    private static BiFunction<String, String, Response> route(String route) {
        return switch (route) {
            case "get" -> (key, code) -> withKey(key).get("/api/v1/links/" + code);
            case "delete" -> (key, code) -> withKey(key).delete("/api/v1/links/" + code);
            case "stats" -> (key, code) -> withKey(key).get("/api/v1/links/" + code + "/stats");
            default -> throw new IllegalArgumentException(route);
        };
    }

    private static io.restassured.specification.RequestSpecification withKey(String key) {
        return key == null ? given() : given().header("X-Api-Key", key);
    }

    private static void assertProblem(Response r, int status) {
        r.then()
                .statusCode(status)
                .contentType(startsWith("application/problem+json"))
                .body("status", equalTo(status));
    }

    @ParameterizedTest
    @ValueSource(strings = {"get", "delete", "stats"})
    void anotherOwnersLinkIs403AndUnchanged(String route) {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String code = newLink(owner);

        assertProblem(route(route).apply(other, code), 403);

        given().redirects().follow(false).get("/" + code).then().statusCode(302);
    }

    @ParameterizedTest
    @ValueSource(strings = {"get", "delete", "stats"})
    void unknownCodeIs404WithAValidKey(String route) {
        assertProblem(route(route).apply(newOwnerKey(), "nx" + RUN + route), 404);
    }

    @ParameterizedTest
    @ValueSource(strings = {"get", "delete", "stats"})
    void missingOrWrongKeyIs401EvenForUnknownCodes(String route) {
        String code = newLink(newOwnerKey());
        assertProblem(route(route).apply(null, code), 401);
        assertProblem(route(route).apply("wrong", code), 401);
        assertProblem(route(route).apply(null, "nx" + RUN + route), 401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"get", "stats"})
    void ownerGets200(String route) {
        String owner = newOwnerKey();
        String code = newLink(owner);

        route(route).apply(owner, code).then().statusCode(200).body("code", equalTo(code));
    }
}
