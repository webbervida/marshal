package app.shortlink.api;

import app.shortlink.domain.CampaignStats;
import java.util.List;

/**
 * {campaign, totalClicks, clicksByDay: [{date, clicks}], links: [{code, totalClicks}]}; dates are UTC
 * {@code YYYY-MM-DD}, the same day shape as per-link stats.
 */
public record CampaignStatsResponse(
        String campaign, long totalClicks, List<DayClicks> clicksByDay, List<LinkClicks> links) {

    public record DayClicks(String date, long clicks) {}

    public record LinkClicks(String code, long totalClicks) {}

    static CampaignStatsResponse from(CampaignStats stats) {
        return new CampaignStatsResponse(
                stats.campaign(),
                stats.totalClicks(),
                stats.clicksByDay().stream()
                        .map(d -> new DayClicks(d.date().toString(), d.clicks()))
                        .toList(),
                stats.links().stream()
                        .map(l -> new LinkClicks(l.code(), l.totalClicks()))
                        .toList());
    }
}
