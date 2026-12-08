package app.shortlink.security;

import app.shortlink.domain.OwnerId;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** The owner authenticated by {@link ApiKeyAuthenticationFilter} for the current request. */
public final class CurrentOwner {

    private CurrentOwner() {}

    /** The caller's owner id; only call on routes that require authentication. */
    public static OwnerId require() {
        Authentication auth =
                SecurityContextHolder.getContextHolderStrategy().getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof OwnerId owner) {
            return owner;
        }
        throw new IllegalStateException("no authenticated owner on this request");
    }
}
