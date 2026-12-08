package app.shortlink.support;

import static io.restassured.RestAssured.given;

import io.restassured.RestAssured;
import io.restassured.response.Response;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Black-box HTTP plumbing for the project's own *HttpTest classes. A pool of owners with per-run keys is bootstrapped
 * through shortlink.security.bootstrap-keys; each test takes fresh owners so tests stay independent. Subclasses share
 * one application context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class HttpTestBase {

    protected static final String RUN =
            UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    private static final int OWNER_POOL_SIZE = 200;
    private static final AtomicInteger NEXT_OWNER = new AtomicInteger();

    @LocalServerPort
    protected int port;

    @DynamicPropertySource
    static void bootstrapKeys(DynamicPropertyRegistry registry) {
        registry.add("shortlink.security.bootstrap-keys", () -> {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < OWNER_POOL_SIZE; i++) {
                sb.append(i == 0 ? "" : ",").append(ownerName(i)).append(':').append(apiKey(i));
            }
            return sb.toString();
        });
    }

    @BeforeEach
    void setUpPort() {
        RestAssured.port = port;
    }

    protected static String ownerName(int i) {
        return "it" + RUN + "o" + i;
    }

    protected static String apiKey(int i) {
        return "it" + RUN + "key" + i;
    }

    /** Index of a fresh owner (see {@link #ownerName} and {@link #apiKey}). */
    protected static int newOwner() {
        int i = NEXT_OWNER.getAndIncrement();
        if (i >= OWNER_POOL_SIZE) {
            throw new IllegalStateException("owner pool exhausted; raise OWNER_POOL_SIZE");
        }
        return i;
    }

    protected static String newOwnerKey() {
        return apiKey(newOwner());
    }

    protected static Response post(String apiKey, String json) {
        return given().header("X-Api-Key", apiKey)
                .contentType("application/json")
                .body(json)
                .when()
                .post("/api/v1/links");
    }

    protected static Response get(String apiKey, String path) {
        return given().header("X-Api-Key", apiKey).when().get(path);
    }
}
