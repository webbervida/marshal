package app.shortlink.config;

import app.shortlink.domain.CreationRateLimiter;
import app.shortlink.persistence.PostgresCreationRateLimiter;
import io.github.bucket4j.distributed.jdbc.PrimaryKeyMapper;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.postgresql.Bucket4jPostgreSQL;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Per-owner creation rate limit (shortlink.rate-limit.*, ADR 0002): Bucket4j's select-for-update PostgreSQL proxy
 * manager on table rate_limit_bucket (migration V4), shared by every instance on the same database.
 */
@Configuration
public class RateLimitConfig {

    static final int DEFAULT_CREATIONS_PER_MINUTE = 60;

    @Bean
    ProxyManager<String> rateLimitBuckets(DataSource dataSource) {
        return Bucket4jPostgreSQL.selectForUpdateBasedBuilder(dataSource)
                .primaryKeyMapper(PrimaryKeyMapper.STRING)
                .table("rate_limit_bucket")
                .idColumn("id")
                .stateColumn("state")
                .expiresAtColumn("expires_at")
                .build();
    }

    @Bean
    CreationRateLimiter creationRateLimiter(ProxyManager<String> rateLimitBuckets, ShortlinkProperties properties) {
        return new PostgresCreationRateLimiter(rateLimitBuckets, creationsPerMinute(properties));
    }

    static int creationsPerMinute(ShortlinkProperties properties) {
        ShortlinkProperties.RateLimit rateLimit = properties.rateLimit();
        return rateLimit == null || rateLimit.creationsPerMinute() <= 0
                ? DEFAULT_CREATIONS_PER_MINUTE
                : rateLimit.creationsPerMinute();
    }
}
