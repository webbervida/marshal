package app.shortlink.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Click statistics over one owner's links tagged with a campaign. {@code clicksByDay} is ascending by UTC date and
 * holds only days with clicks; {@code links} holds every tagged link of the owner (also with 0 clicks), ascending by
 * code. {@code totalClicks} is the sum of the per-link counts.
 */
public record CampaignStats(String campaign, long totalClicks, List<DayClicks> clicksByDay, List<LinkClicks> links) {

    public CampaignStats {
        Objects.requireNonNull(campaign, "campaign");
        clicksByDay = List.copyOf(clicksByDay);
        links = List.copyOf(links);
    }

    /** Stats of a campaign without links. */
    public static CampaignStats empty(String campaign) {
        return new CampaignStats(campaign, 0, List.of(), List.of());
    }

    public record DayClicks(LocalDate date, long clicks) {
        public DayClicks {
            Objects.requireNonNull(date, "date");
        }
    }

    public record LinkClicks(String code, long totalClicks) {
        public LinkClicks {
            Objects.requireNonNull(code, "code");
        }
    }
}
