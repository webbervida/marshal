package app.shortlink.domain;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Validation of link creation input: url and alias format, expiresAt parsing/range/future, Idempotency-Key checks and
 * the idempotency request hash.
 */
public final class LinkValidationService {

    /** Maximum Idempotency-Key length; longer keys are refused (400). */
    public static final int MAX_IDEMPOTENCY_KEY_LENGTH = 255;

    /** Accepted expiresAt range (inclusive): years 0001-9999 UTC, well inside what the database can store. */
    static final Instant MIN_EXPIRES_AT = Instant.parse("0001-01-01T00:00:00Z");

    static final Instant MAX_EXPIRES_AT = Instant.parse("9999-12-31T23:59:59.999999Z");

    private final UrlPolicy urlPolicy;
    private final AliasPolicy aliasPolicy;
    private final CampaignPolicy campaignPolicy;

    /** Validation with the campaigns feature off. */
    public LinkValidationService(UrlPolicy urlPolicy, AliasPolicy aliasPolicy) {
        this(urlPolicy, aliasPolicy, CampaignPolicy.disabled());
    }

    public LinkValidationService(UrlPolicy urlPolicy, AliasPolicy aliasPolicy, CampaignPolicy campaignPolicy) {
        this.urlPolicy = Objects.requireNonNull(urlPolicy, "urlPolicy");
        this.aliasPolicy = Objects.requireNonNull(aliasPolicy, "aliasPolicy");
        this.campaignPolicy = Objects.requireNonNull(campaignPolicy, "campaignPolicy");
    }

    /** The normalized url; {@link InvalidInputException} when it is not acceptable. */
    public String normalizeUrl(String raw) {
        return urlPolicy.normalize(raw);
    }

    /** The validated alias, or null when no alias was given. */
    public String validateAlias(String alias) {
        return alias == null ? null : aliasPolicy.validate(alias);
    }

    /** The validated campaign, or null when none was given; see {@link CampaignPolicy#forCreate}. */
    public String validateCampaign(String raw) {
        return campaignPolicy.forCreate(raw);
    }

    /** The parsed expiresAt truncated to microseconds, or null when absent. */
    public Instant parseExpiresAt(String raw) {
        if (raw == null) {
            return null;
        }
        Instant expiresAt;
        try {
            // Microseconds is what the database stores: truncate once here so hash, row and response agree.
            expiresAt = Instant.parse(raw).truncatedTo(ChronoUnit.MICROS);
        } catch (DateTimeParseException e) {
            throw new InvalidInputException("expiresAt must be an ISO-8601 instant, e.g. 2026-12-31T23:59:59Z");
        }
        if (expiresAt.isBefore(MIN_EXPIRES_AT) || expiresAt.isAfter(MAX_EXPIRES_AT)) {
            throw new InvalidInputException("expiresAt must be between year 0001 and year 9999 (UTC)");
        }
        return expiresAt;
    }

    /** Refuses an expiresAt at or before {@code now}; null (no expiry) passes. */
    public void requireFuture(Instant expiresAt, Instant now) {
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw new InvalidInputException("expiresAt must be in the future");
        }
    }

    /** The key itself when it is not blank and at most {@link #MAX_IDEMPOTENCY_KEY_LENGTH} characters long. */
    public String validateIdempotencyKey(String key) {
        if (key.isBlank()) {
            throw new InvalidInputException("Idempotency-Key must not be blank");
        }
        if (key.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new InvalidInputException(
                    "Idempotency-Key must be at most " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
        }
        return key;
    }

    /** The idempotency claim of a validated request, or null when no Idempotency-Key was given. */
    public IdempotencyClaim claimFor(OwnerId owner, String key, String url, String alias, Instant expiresAt) {
        return claimFor(owner, key, url, alias, expiresAt, null);
    }

    /** The idempotency claim of a validated request incl. its campaign, or null when no Idempotency-Key was given. */
    public IdempotencyClaim claimFor(
            OwnerId owner, String key, String url, String alias, Instant expiresAt, String campaign) {
        return key == null
                ? null
                : new IdempotencyClaim(
                        owner, validateIdempotencyKey(key), requestHash(url, alias, expiresAt, campaign));
    }

    /** hex SHA-256 of {@code normalizedUrl|alias|expiresAt}; absent parts are empty. */
    public static String requestHash(String normalizedUrl, String alias, Instant expiresAt) {
        return requestHash(normalizedUrl, alias, expiresAt, null);
    }

    /**
     * hex SHA-256 of {@code normalizedUrl|alias|expiresAt}, followed by {@code |campaign} only when a campaign is
     * given, so hashes of untagged requests stay identical to the ones already stored (ADR 0011).
     */
    public static String requestHash(String normalizedUrl, String alias, Instant expiresAt, String campaign) {
        String base = normalizedUrl + "|" + (alias == null ? "" : alias) + "|"
                + (expiresAt == null ? "" : expiresAt.toString());
        return Sha256.hex(campaign == null ? base : base + "|" + campaign);
    }
}
