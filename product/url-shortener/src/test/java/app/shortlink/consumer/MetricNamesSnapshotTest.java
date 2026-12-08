package app.shortlink.consumer;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;

import io.restassured.RestAssured;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Owned by SRE: alert rules and dashboards depend on these metric names (HOUSE-RULES.md rule 2). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MetricNamesSnapshotTest {

    @LocalServerPort
    int port;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
    }

    @Test
    void frozenMetricNamesAreExposed() {
        given().when()
                .get("/actuator/prometheus")
                .then()
                .statusCode(200)
                .body(containsString("shortlink_clicks_dropped_total"));
    }
}
