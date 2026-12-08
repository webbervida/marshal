package app.shortlink.domain;

/** Port: aggregates the clicks of one owner's links in one campaign (see {@link CampaignStats} for ordering rules). */
public interface CampaignStatsQuery {

    /** Stats over the owner's links tagged exactly (case-sensitive) with the campaign; zeros and empty lists if none. */
    CampaignStats statsFor(OwnerId owner, String campaign);
}
