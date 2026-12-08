package app.shortlink.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Runtime feature flags ({@code shortlink.features.*}). Defaults live in application.yml and are documented in the
 * README.
 *
 * @param campaigns campaigns on links and the campaign stats route (ADR 0010); default false
 */
@ConfigurationProperties("shortlink.features")
public record FeatureProperties(boolean campaigns) {}
