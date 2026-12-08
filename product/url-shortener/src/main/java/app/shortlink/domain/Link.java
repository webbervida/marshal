package app.shortlink.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * A short link. {@code url} is always the normalized url (punycode host); {@code expiresAt} is null when the link
 * never expires; {@code campaign} is null when the link has none.
 */
public record Link(
        String code,
        OwnerId owner,
        String url,
        Instant expiresAt,
        boolean disabled,
        Instant createdAt,
        String campaign) {
    public Link {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /** A link without campaign. */
    public Link(String code, OwnerId owner, String url, Instant expiresAt, boolean disabled, Instant createdAt) {
        this(code, owner, url, expiresAt, disabled, createdAt, null);
    }

    /** This link with the given campaign (null for none). */
    public Link withCampaign(String newCampaign) {
        return new Link(code, owner, url, expiresAt, disabled, createdAt, newCampaign);
    }

    public boolean isOwnedBy(OwnerId candidate) {
        return owner.equals(candidate);
    }
}
