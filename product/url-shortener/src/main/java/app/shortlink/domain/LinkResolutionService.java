package app.shortlink.domain;

import java.time.Clock;
import java.util.Objects;

/** Resolution of a code to its target url for the public redirect. */
public final class LinkResolutionService {

    private final RedirectLookup redirectLookup;
    private final Clock clock;

    public LinkResolutionService(RedirectLookup redirectLookup, Clock clock) {
        this.redirectLookup = Objects.requireNonNull(redirectLookup, "redirectLookup");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * The stored normalized target url of a followable link. Disabled state is checked on every hit, so a cached
     * snapshot never revives a disabled link. Expiry is also checked on every hit against the clock. Check order:
     * unknown, then disabled (takes precedence), then expired.
     *
     * @throws LinkNotFoundException unknown code
     * @throws LinkGoneException reason {@code DISABLED} for a disabled link (also when it has expired), reason
     *     {@code EXPIRED} for a link whose expiresAt is at or before now
     */
    public String resolve(String code) {
        Objects.requireNonNull(code, "code");
        Link link = redirectLookup.find(code).orElseThrow(LinkNotFoundException::new);
        if (link.disabled()) {
            throw new LinkGoneException(LinkGoneException.Reason.DISABLED);
        }
        if (link.expiresAt() != null && !link.expiresAt().isAfter(clock.instant())) {
            throw new LinkGoneException(LinkGoneException.Reason.EXPIRED);
        }
        return link.url();
    }
}
