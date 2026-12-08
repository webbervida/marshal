package app.shortlink.api;

import app.shortlink.domain.CreationRateLimiter;
import app.shortlink.security.CurrentOwner;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Objects;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Per-owner creation limit on POST /api/v1/links (REQ-038). Runs after the security filter chain (so the owner is
 * known and 401s never reach it) and before the handler binds the body (so 400s and idempotent replays count). A
 * refusal throws {@link app.shortlink.domain.RateLimitedException}, which the exception handler turns into 429.
 */
public final class RateLimitInterceptor implements HandlerInterceptor {

    private final CreationRateLimiter limiter;

    public RateLimitInterceptor(CreationRateLimiter limiter) {
        this.limiter = Objects.requireNonNull(limiter, "limiter");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (HttpMethod.POST.matches(request.getMethod())) {
            limiter.consume(CurrentOwner.require());
        }
        return true;
    }
}
