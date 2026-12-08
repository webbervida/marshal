package app.shortlink.security;

import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.OwnerId;
import jakarta.servlet.DispatcherType;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Stateless API security. Public: the ping slice, health probes, GET metrics/prometheus (ADR 0007) and the redirect
 * GET /{code}. Authenticated by X-Api-Key: the owner API under
 * /api/v1/links and /api/v1/campaigns (missing or unknown key -> 401 Problem Details). Every other route is denied until a feature
 * explicitly opens it.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ObjectProvider<ApiKeyStore> apiKeyStore) throws Exception {
        RequestMatcher ownerApi = new OrRequestMatcher(
                PathPatternRequestMatcher.withDefaults().matcher("/api/v1/links"),
                PathPatternRequestMatcher.withDefaults().matcher("/api/v1/links/**"),
                PathPatternRequestMatcher.withDefaults().matcher("/api/v1/campaigns/**"));
        // Public redirect: GET of a single path segment only (/{code}); deeper paths stay denied.
        RequestMatcher publicRedirect = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/{code}");
        // Operational metrics are public (ADR 0007); info and every other actuator endpoint stay denied.
        RequestMatcher publicMetrics = new OrRequestMatcher(
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/actuator/metrics"),
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/actuator/metrics/**"),
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/actuator/prometheus"));
        // Without a store (e.g. web slices that do not need auth) no key authenticates: fail closed.
        ApiKeyStore store = apiKeyStore.getIfAvailable(NoApiKeys::new);
        ProblemAccessDeniedHandler forbidden = new ProblemAccessDeniedHandler();

        http.csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .addFilterBefore(new ApiKeyAuthenticationFilter(store, ownerApi), AnonymousAuthenticationFilter.class)
                .exceptionHandling(
                        e -> e.defaultAuthenticationEntryPointFor(new ProblemAuthenticationEntryPoint(), ownerApi)
                                .defaultAuthenticationEntryPointFor(forbidden, AnyRequestMatcher.INSTANCE)
                                .accessDeniedHandler(forbidden))
                // Error dispatches only render the status of a response that already failed (Problem Details).
                .authorizeHttpRequests(a -> a.dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        .requestMatchers("/api/v1/ping", "/actuator/health/**")
                        .permitAll()
                        .requestMatchers(publicRedirect)
                        .permitAll()
                        .requestMatchers(publicMetrics)
                        .permitAll()
                        .requestMatchers(ownerApi)
                        .authenticated()
                        .anyRequest()
                        .denyAll());
        return http.build();
    }

    private static final class NoApiKeys implements ApiKeyStore {
        @Override
        public Optional<OwnerId> findOwnerByKeyHash(String keyHash) {
            return Optional.empty();
        }

        @Override
        public void upsert(String keyHash, OwnerId owner) {
            throw new UnsupportedOperationException("no API key store configured");
        }
    }
}
