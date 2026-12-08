package app.shortlink.security;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;

import app.shortlink.support.HttpTestBase;
import org.junit.jupiter.api.Test;

/** ADR 0007: GET metrics and prometheus are public; other actuator endpoints and methods stay denied. */
class ActuatorAccessHttpTest extends HttpTestBase {

    @Test
    void droppedClicksMetricIsPublic() {
        given().get("/actuator/metrics/shortlink.clicks.dropped")
                .then()
                .statusCode(200)
                .body("name", equalTo("shortlink.clicks.dropped"));
    }

    @Test
    void prometheusIsPublicAndExposesTheCounter() {
        given().get("/actuator/prometheus")
                .then()
                .statusCode(200)
                .body(containsString("shortlink_clicks_dropped_total"));
    }

    @Test
    void infoAndNonGetMethodsStayDenied() {
        given().get("/actuator/info").then().statusCode(403);
        given().post("/actuator/metrics/shortlink.clicks.dropped").then().statusCode(403);
    }
}
