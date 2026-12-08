package app.shortlink.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.OwnerId;
import app.shortlink.domain.Sha256;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

class ApiKeyBootstrapTest {

    @Test
    void parsesOwnerKeyPairs() {
        List<ApiKeyBootstrap.Entry> entries = ApiKeyBootstrap.parse(" alice:k1 , bob:k2:with-colon ,");

        assertThat(entries)
                .containsExactly(
                        new ApiKeyBootstrap.Entry(new OwnerId("alice"), "k1"),
                        new ApiKeyBootstrap.Entry(new OwnerId("bob"), "k2:with-colon"));
    }

    @Test
    void emptyValueMeansNoKeys() {
        assertThat(ApiKeyBootstrap.parse("")).isEmpty();
        assertThat(ApiKeyBootstrap.parse(null)).isEmpty();
    }

    @Test
    void malformedEntriesFailWithoutRevealingTheKey() {
        assertThatThrownBy(() -> ApiKeyBootstrap.parse("alice:k1,secretkey"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("#2")
                .message()
                .doesNotContain("secretkey");
        assertThatThrownBy(() -> ApiKeyBootstrap.parse(":secretkey"))
                .isInstanceOf(IllegalStateException.class)
                .message()
                .doesNotContain("secretkey");
        assertThatThrownBy(() -> ApiKeyBootstrap.parse("alice:"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("alice");
    }

    @Test
    void entryToStringRedactsTheKey() {
        assertThat(new ApiKeyBootstrap.Entry(new OwnerId("alice"), "secretkey").toString())
                .doesNotContain("secretkey");
    }

    @Test
    void runUpsertsOnlyHashes() {
        Map<String, OwnerId> stored = new LinkedHashMap<>();
        ApiKeyStore store = new ApiKeyStore() {
            @Override
            public Optional<OwnerId> findOwnerByKeyHash(String keyHash) {
                return Optional.ofNullable(stored.get(keyHash));
            }

            @Override
            public void upsert(String keyHash, OwnerId owner) {
                stored.put(keyHash, owner);
            }
        };
        ShortlinkProperties properties = new ShortlinkProperties(
                "localhost", List.of(), new ShortlinkProperties.Security("alice:k1,bob:k2"), null, null, null);

        new ApiKeyBootstrap(properties, store).run(new DefaultApplicationArguments());

        assertThat(stored)
                .containsExactly(
                        Map.entry(Sha256.hex("k1"), new OwnerId("alice")),
                        Map.entry(Sha256.hex("k2"), new OwnerId("bob")));
    }
}
