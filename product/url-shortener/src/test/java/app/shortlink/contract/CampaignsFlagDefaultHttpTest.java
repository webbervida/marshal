package app.shortlink.contract;

import org.junit.jupiter.api.Test;

/**
 * URL-303 REQ-006: shortlink.features.campaigns defaults to false. This class sets no flag override (only the
 * contract's bootstrap keys), so it runs against application.yml defaults; the off-state is observed over HTTP.
 */
class CampaignsFlagDefaultHttpTest extends CampaignContractSupport {

    @Test
    void req006_defaultFlagOffRejectsCampaignOnCreate() {
        String key = newOwnerKey();
        assertProblem(create(key, json("url", "https://example.com/default", "campaign", "x")), 400);
        assertNoLinks(key);
    }

    @Test
    void req006_defaultFlagOffCampaignStatsIs404() {
        String key = newOwnerKey();
        assertProblem(campaignStats(key, uniqueCampaign()), 404);
    }
}
