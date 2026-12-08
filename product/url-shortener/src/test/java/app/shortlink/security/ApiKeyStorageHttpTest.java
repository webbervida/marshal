package app.shortlink.security;

import static org.assertj.core.api.Assertions.assertThat;

import app.shortlink.domain.Sha256;
import app.shortlink.support.HttpTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** REQ-041: the api_key table holds the SHA-256 hash of each bootstrapped key and never the key itself. */
class ApiKeyStorageHttpTest extends HttpTestBase {

    @Autowired
    JdbcClient jdbc;

    @Test
    void onlyTheHashOfEachKeyIsStored() {
        int i = newOwner();
        String key = apiKey(i);

        post(key, "{\"url\":\"https://example.org/hash\"}").then().statusCode(201);

        List<Map<String, Object>> rows = jdbc.sql("SELECT * FROM api_key WHERE owner = :owner")
                .param("owner", ownerName(i))
                .query()
                .listOfRows();
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().get("key_hash")).isEqualTo(Sha256.hex(key));
        assertThat(rows.getFirst().values())
                .noneMatch(v -> v != null && v.toString().contains(key));

        Integer plaintext = jdbc.sql(
                        "SELECT count(*) FROM api_key WHERE key_hash = :key OR owner = :key OR key_hash LIKE :like")
                .param("key", key)
                .param("like", "%" + key + "%")
                .query(Integer.class)
                .single();
        assertThat(plaintext).isZero();
    }
}
