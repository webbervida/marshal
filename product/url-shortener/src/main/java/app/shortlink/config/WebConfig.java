package app.shortlink.config;

import app.shortlink.api.RateLimitInterceptor;
import app.shortlink.domain.CreationRateLimiter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * MVC wiring: the creation rate limit interceptor on POST /api/v1/links. Web slices without a limiter bean (they load
 * no persistence) run without the interceptor; the full application always has one (RateLimitConfig).
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final ObjectProvider<CreationRateLimiter> limiter;

    public WebConfig(ObjectProvider<CreationRateLimiter> limiter) {
        this.limiter = limiter;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        CreationRateLimiter rateLimiter = limiter.getIfAvailable();
        if (rateLimiter != null) {
            registry.addInterceptor(new RateLimitInterceptor(rateLimiter)).addPathPatterns("/api/v1/links");
        }
    }
}
