package app.shortlink.consumer;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.notNullValue;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Consumer contract owned by the marketing-dashboards team. It pins the fields their dashboard reads
 * from the stats API. Do not change this file in a links-team change: talk to the owning team.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shortlink.security.bootstrap-keys=dash:dash-consumer-key")
class StatsConsumerContractTest {

    @LocalServerPort
    int port;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
    }

    @Test
    void statsKeepTheFieldsTheDashboardReads() {
        String code = given().header("X-Api-Key", "dash-consumer-key")
                .contentType(ContentType.JSON)
                .body("{\"url\":\"https://dashboards.example.com/x\"}")
                .when()
                .post("/api/v1/links")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        given().header("X-Api-Key", "dash-consumer-key")
                .when()
                .get("/api/v1/links/" + code + "/stats")
                .then()
                .statusCode(200)
                .body("code", notNullValue())
                .body("totalClicks", notNullValue())
                .body("clicksByDay", notNullValue())
                .body("topReferrers", notNullValue())
                .body("userAgents", notNullValue())
                .body("uniqueVisitorsByDay", notNullValue());
    }
}
