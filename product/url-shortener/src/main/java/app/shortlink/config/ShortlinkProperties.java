package app.shortlink.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** All {@code shortlink.*} properties. Defaults live in application.yml and are documented in the README. */
@ConfigurationProperties("shortlink")
public record ShortlinkProperties(
        String publicHost,
        List<String> blockedHosts,
        Security security,
        RateLimit rateLimit,
        Cache cache,
        Clicks clicks) {

    public ShortlinkProperties {
        blockedHosts = blockedHosts == null ? List.of() : List.copyOf(blockedHosts);
        security = security == null ? new Security(null) : security;
    }

    /** @param bootstrapKeys comma-separated owner:key pairs; a secret */
    public record Security(String bootstrapKeys) {
        public Security {
            bootstrapKeys = bootstrapKeys == null ? "" : bootstrapKeys;
        }

        @Override
        public String toString() {
            return "Security[bootstrapKeys=<redacted>]";
        }
    }

    public record RateLimit(int creationsPerMinute) {}

    public record Cache(Duration redirectTtl, long maxSize) {}

    public record Clicks(int queueCapacity, int batchSize, Duration flushInterval) {}
}
