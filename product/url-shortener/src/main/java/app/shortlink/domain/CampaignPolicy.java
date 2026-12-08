package app.shortlink.domain;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Campaign rules behind the {@code shortlink.features.campaigns} flag (ADR 0010): 1-64 ASCII characters of
 * {@code [A-Za-z0-9_-]}, case-sensitive, stored exactly as sent. Messages never echo the input.
 */
public final class CampaignPolicy {

    /** Maximum campaign length. */
    public static final int MAX_LENGTH = 64;

    static final String FORMAT_MESSAGE = "campaign must be 1-64 characters of [A-Za-z0-9_-]";
    static final String DISABLED_MESSAGE = "campaign is not enabled";

    // Explicit ASCII ranges and a whole-input match: no Unicode classes, and a trailing "\n" does not match.
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{1," + MAX_LENGTH + "}");

    private static final CampaignPolicy DISABLED = new CampaignPolicy(false);

    private final boolean enabled;

    public CampaignPolicy(boolean enabled) {
        this.enabled = enabled;
    }

    /** The policy with the feature off. */
    public static CampaignPolicy disabled() {
        return DISABLED;
    }

    public boolean enabled() {
        return enabled;
    }

    /**
     * The campaign of a create request: null when absent; {@link InvalidInputException} when the feature is off and a
     * campaign was sent, or when it breaks the format.
     */
    public String forCreate(String raw) {
        if (raw == null) {
            return null;
        }
        if (!enabled) {
            throw new InvalidInputException(DISABLED_MESSAGE);
        }
        return requireValid(raw);
    }

    /** The campaign itself when it matches the format; {@link InvalidInputException} otherwise (also for null). */
    public String requireValid(String campaign) {
        if (campaign == null || !FORMAT.matcher(campaign).matches()) {
            throw new InvalidInputException(FORMAT_MESSAGE);
        }
        return campaign;
    }

    /** The link as clients may see it: with the feature off its campaign is hidden. */
    public Link visible(Link link) {
        Objects.requireNonNull(link, "link");
        if (enabled || link.campaign() == null) {
            return link;
        }
        return link.withCampaign(null);
    }
}
