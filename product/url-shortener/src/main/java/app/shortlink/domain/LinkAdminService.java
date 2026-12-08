package app.shortlink.domain;

import java.util.List;
import java.util.Objects;

/**
 * Owner-scoped management of an owner's links: list, get (the ownership check) and disable. Reads return links as
 * clients may see them ({@link CampaignPolicy#visible}): with the campaigns feature off the campaign is hidden.
 */
public final class LinkAdminService {

    private final LinkStore store;
    private final RedirectLookup redirectLookup;
    private final CampaignPolicy campaignPolicy;

    /** Admin with the campaigns feature off. */
    public LinkAdminService(LinkStore store, RedirectLookup redirectLookup) {
        this(store, redirectLookup, CampaignPolicy.disabled());
    }

    public LinkAdminService(LinkStore store, RedirectLookup redirectLookup, CampaignPolicy campaignPolicy) {
        this.store = Objects.requireNonNull(store, "store");
        this.redirectLookup = Objects.requireNonNull(redirectLookup, "redirectLookup");
        this.campaignPolicy = Objects.requireNonNull(campaignPolicy, "campaignPolicy");
    }

    public List<Link> list(OwnerId owner) {
        return store.findByOwner(Objects.requireNonNull(owner, "owner")).stream()
                .map(campaignPolicy::visible)
                .toList();
    }

    /** The caller's link; {@link LinkNotFoundException} if unknown, {@link NotOwnerException} if not theirs. */
    public Link get(OwnerId owner, String code) {
        return campaignPolicy.visible(owned(owner, code));
    }

    private Link owned(OwnerId owner, String code) {
        Objects.requireNonNull(owner, "owner");
        Link link = store.findByCode(code).orElseThrow(LinkNotFoundException::new);
        if (!link.isOwnedBy(owner)) {
            throw new NotOwnerException();
        }
        return link;
    }

    /**
     * Disables the caller's link and evicts it from the redirect lookup (always, so a stale cached snapshot is
     * dropped even when the row was already disabled). Idempotent. Same 404/403 rules as {@link #get}.
     */
    public void disable(OwnerId owner, String code) {
        Link link = owned(owner, code);
        if (!link.disabled()) {
            store.disable(link.code());
        }
        redirectLookup.evict(link.code());
    }
}
