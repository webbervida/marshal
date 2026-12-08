package app.shortlink.config;

import app.shortlink.domain.LinkStore;
import app.shortlink.domain.RedirectLookup;
import app.shortlink.persistence.CachedRedirectLookup;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Public redirect wiring: the cached lookup (shortlink.cache.*). */
@Configuration
public class RedirectConfig {

    private static final Duration DEFAULT_TTL = Duration.ofSeconds(30);
    private static final long DEFAULT_MAX_SIZE = 100_000L;

    @Bean
    RedirectLookup redirectLookup(LinkStore linkStore, ShortlinkProperties properties, Clock clock) {
        ShortlinkProperties.Cache cache = properties.cache();
        Duration ttl = cache == null || cache.redirectTtl() == null ? DEFAULT_TTL : cache.redirectTtl();
        long maxSize = cache == null || cache.maxSize() <= 0 ? DEFAULT_MAX_SIZE : cache.maxSize();
        return new CachedRedirectLookup(linkStore, ttl, maxSize, clock);
    }
}
