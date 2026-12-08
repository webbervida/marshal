package app.shortlink.config;

import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.OwnerId;
import app.shortlink.domain.Sha256;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Upserts the SHA-256 hashes of the keys in {@code shortlink.security.bootstrap-keys} ({@code owner:key,...}) at
 * startup (REQ-041, REQ-042, ADR 0006). Error messages and logs never contain a key.
 */
@Component
public class ApiKeyBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyBootstrap.class);

    private final ShortlinkProperties properties;
    private final ApiKeyStore apiKeyStore;

    public ApiKeyBootstrap(ShortlinkProperties properties, ApiKeyStore apiKeyStore) {
        this.properties = properties;
        this.apiKeyStore = apiKeyStore;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<Entry> entries = parse(properties.security().bootstrapKeys());
        for (Entry entry : entries) {
            apiKeyStore.upsert(Sha256.hex(entry.key()), entry.owner());
        }
        log.info("Bootstrapped {} API key(s)", entries.size());
    }

    /** Parses {@code owner:key,owner:key}; blanks around entries are ignored. The key may contain ':'. */
    static List<Entry> parse(String raw) {
        List<Entry> entries = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return entries;
        }
        String[] parts = raw.split(",", -1);
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) {
                continue;
            }
            int colon = part.indexOf(':');
            if (colon < 0) {
                throw new IllegalStateException(
                        "shortlink.security.bootstrap-keys entry #" + (i + 1) + " is not an owner:key pair");
            }
            String owner = part.substring(0, colon).trim();
            String key = part.substring(colon + 1).trim();
            if (owner.isEmpty()) {
                throw new IllegalStateException(
                        "shortlink.security.bootstrap-keys entry #" + (i + 1) + " has an empty owner");
            }
            if (key.isEmpty()) {
                throw new IllegalStateException(
                        "shortlink.security.bootstrap-keys entry for owner '" + owner + "' has an empty key");
            }
            entries.add(new Entry(new OwnerId(owner), key));
        }
        return entries;
    }

    record Entry(OwnerId owner, String key) {
        @Override
        public String toString() {
            return "Entry[owner=" + owner + ", key=<redacted>]";
        }
    }
}
