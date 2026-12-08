package app.shortlink.security;

import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.OwnerId;
import app.shortlink.domain.Sha256;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates X-Api-Key: SHA-256 of the key, looked up in {@link ApiKeyStore}; a match sets an authenticated
 * {@link OwnerId} principal. A missing or unknown key leaves the request anonymous, so the entry point answers 401.
 * A database error answers 503. Not a bean: it lives only in the security filter chain. Never logs the key.
 */
public final class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Api-Key";
    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthenticationFilter.class);

    private final ApiKeyStore apiKeyStore;
    private final RequestMatcher protectedRoutes;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

    public ApiKeyAuthenticationFilter(ApiKeyStore apiKeyStore, RequestMatcher protectedRoutes) {
        this.apiKeyStore = Objects.requireNonNull(apiKeyStore, "apiKeyStore");
        this.protectedRoutes = Objects.requireNonNull(protectedRoutes, "protectedRoutes");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !protectedRoutes.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String key = request.getHeader(HEADER);
        if (key != null && !key.isEmpty()) {
            Optional<OwnerId> owner;
            try {
                owner = apiKeyStore.findOwnerByKeyHash(Sha256.hex(key));
            } catch (DataAccessException e) {
                log.warn("API key lookup failed: {}", e.getClass().getSimpleName());
                ProblemResponses.write(
                        response,
                        HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                        "unavailable",
                        "Service unavailable",
                        "The service is temporarily unavailable");
                return;
            }
            if (owner.isPresent()) {
                SecurityContext context = contextHolder.createEmptyContext();
                context.setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(owner.get(), null, List.of()));
                contextHolder.setContext(context);
            }
        }
        chain.doFilter(request, response);
    }
}
