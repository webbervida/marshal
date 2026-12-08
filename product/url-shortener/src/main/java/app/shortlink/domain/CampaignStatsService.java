package app.shortlink.domain;

import java.util.Objects;

/** Owner-only campaign statistics behind the {@code shortlink.features.campaigns} flag (ADR 0010, 0012). */
public final class CampaignStatsService {

    private final CampaignPolicy policy;
    private final CampaignStatsQuery query;

    public CampaignStatsService(CampaignPolicy policy, CampaignStatsQuery query) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.query = Objects.requireNonNull(query, "query");
    }

    /**
     * Stats over the owner's links in the campaign. Checks in this order: feature flag, campaign format, query.
     *
     * @throws FeatureDisabledException the feature is off
     * @throws InvalidInputException the campaign breaks the format
     */
    public CampaignStats stats(OwnerId owner, String campaign) {
        Objects.requireNonNull(owner, "owner");
        if (!policy.enabled()) {
            throw new FeatureDisabledException();
        }
        String valid = policy.requireValid(campaign);
        return query.statsFor(owner, valid);
    }
}
