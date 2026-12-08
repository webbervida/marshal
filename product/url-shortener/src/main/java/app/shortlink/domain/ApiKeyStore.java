package app.shortlink.domain;

import java.util.Optional;

/** Port: API keys, stored and looked up only by their hex SHA-256 hash (REQ-041). */
public interface ApiKeyStore {

    Optional<OwnerId> findOwnerByKeyHash(String keyHash);

    /** Inserts the hash, or reassigns it to the given owner if it exists. */
    void upsert(String keyHash, OwnerId owner);
}
