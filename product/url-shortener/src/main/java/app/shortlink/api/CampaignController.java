package app.shortlink.api;

import app.shortlink.domain.CampaignStatsService;
import app.shortlink.security.CurrentOwner;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Owner-only campaign statistics (URL-303). Requires X-Api-Key (401 first); then 404 while the feature is off, then
 * 400 for a malformed campaign. Not rate limited, like per-link stats.
 */
@RestController
public class CampaignController {

    private final CampaignStatsService campaignStatsService;

    public CampaignController(CampaignStatsService campaignStatsService) {
        this.campaignStatsService = campaignStatsService;
    }

    @GetMapping("/api/v1/campaigns/{campaign}/stats")
    public CampaignStatsResponse stats(@PathVariable String campaign) {
        return CampaignStatsResponse.from(campaignStatsService.stats(CurrentOwner.require(), campaign));
    }
}
