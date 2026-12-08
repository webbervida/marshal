package app.shortlink.common;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Style 3: black-box HTTP test against the real running app and database. This is the style the
 * frozen acceptance contract uses: routes and status codes only, never class names.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PingHttpTest {

    @LocalServerPort
    int port;

    @BeforeEach
    void setUp() {
        io.restassured.RestAssured.port = port;
    }

    @Test
    void pingOverHttp() {
        given().when().get("/api/v1/ping").then().statusCode(200).body("status", equalTo("ok"));
    }

    @Test
    void unknownRoutesAreDeniedByDefault() {
        given().when().get("/api/v1/anything").then().statusCode(403);
    }

    @Test
    void readinessProbeIsUp() {
        given().when().get("/actuator/health/readiness").then().statusCode(200);
    }
}
