package app.shortlink.persistence;

import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.OwnerId;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@link ApiKeyStore} on the {@code api_key} table. Only hashes ever reach this class. */
@Repository
public class JdbcApiKeyStore implements ApiKeyStore {

    private final JdbcClient jdbc;

    public JdbcApiKeyStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<OwnerId> findOwnerByKeyHash(String keyHash) {
        return jdbc.sql("SELECT owner FROM api_key WHERE key_hash = :hash")
                .param("hash", keyHash)
                .query((rs, row) -> new OwnerId(rs.getString("owner")))
                .optional();
    }

    @Override
    public void upsert(String keyHash, OwnerId owner) {
        jdbc.sql("""
                        INSERT INTO api_key (key_hash, owner) VALUES (:hash, :owner)
                        ON CONFLICT (key_hash) DO UPDATE SET owner = EXCLUDED.owner
                        """).param("hash", keyHash).param("owner", owner.value()).update();
    }
}
