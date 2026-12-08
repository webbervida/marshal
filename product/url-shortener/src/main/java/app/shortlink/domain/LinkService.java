package app.shortlink.domain;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Facade over the link services: creation ({@link LinkCreationService}), validation ({@link LinkValidationService}),
 * resolution ({@link LinkResolutionService}), admin ({@link LinkAdminService}) and analytics
 * ({@link LinkAnalyticsService}). Holds no logic of its own; every method is a single delegation.
 */
public final class LinkService {

    /** Attempts at finding a free generated code before giving up (503). */
    public static final int MAX_CODE_ATTEMPTS = LinkCreationService.MAX_CODE_ATTEMPTS;

    /** Maximum Idempotency-Key length; longer keys are refused (400). */
    public static final int MAX_IDEMPOTENCY_KEY_LENGTH = LinkValidationService.MAX_IDEMPOTENCY_KEY_LENGTH;

    /** Maximum number of referrer hosts reported (REQ-033). */
    public static final int TOP_REFERRERS = LinkAnalyticsService.TOP_REFERRERS;

    /** Accepted expiresAt range (inclusive): years 0001-9999 UTC, well inside what the database can store. */
    static final Instant MIN_EXPIRES_AT = LinkValidationService.MIN_EXPIRES_AT;

    static final Instant MAX_EXPIRES_AT = LinkValidationService.MAX_EXPIRES_AT;

    private final LinkCreationService creation;
    private final LinkResolutionService resolution;
    private final LinkAdminService admin;
    private final LinkAnalyticsService analytics;

    public LinkService(
            LinkStore store,
            UrlPolicy urlPolicy,
            AliasPolicy aliasPolicy,
            CodeGenerator codeGenerator,
            RedirectLookup redirectLookup,
            Clock clock) {
        this(store, urlPolicy, aliasPolicy, codeGenerator, redirectLookup, clock, null);
    }

    public LinkService(
            LinkStore store,
            UrlPolicy urlPolicy,
            AliasPolicy aliasPolicy,
            CodeGenerator codeGenerator,
            RedirectLookup redirectLookup,
            Clock clock,
            ClickStatsQuery statsQuery) {
        this(
                store,
                urlPolicy,
                aliasPolicy,
                codeGenerator,
                redirectLookup,
                clock,
                statsQuery,
                CampaignPolicy.disabled());
    }

    public LinkService(
            LinkStore store,
            UrlPolicy urlPolicy,
            AliasPolicy aliasPolicy,
            CodeGenerator codeGenerator,
            RedirectLookup redirectLookup,
            Clock clock,
            ClickStatsQuery statsQuery,
            CampaignPolicy campaignPolicy) {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(urlPolicy, "urlPolicy");
        Objects.requireNonNull(aliasPolicy, "aliasPolicy");
        Objects.requireNonNull(codeGenerator, "codeGenerator");
        Objects.requireNonNull(redirectLookup, "redirectLookup");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(campaignPolicy, "campaignPolicy");
        LinkValidationService validation = new LinkValidationService(urlPolicy, aliasPolicy, campaignPolicy);
        this.creation = new LinkCreationService(store, codeGenerator, validation, clock);
        this.resolution = new LinkResolutionService(redirectLookup, clock);
        this.admin = new LinkAdminService(store, redirectLookup, campaignPolicy);
        this.analytics = new LinkAnalyticsService(admin, statsQuery);
    }

    public CreateLinkResult create(OwnerId owner, CreateLinkCommand command) {
        return creation.create(owner, command, null);
    }

    /** See {@link LinkCreationService#create}; {@code idempotencyKey} is the header value or null when absent. */
    public CreateLinkResult create(OwnerId owner, CreateLinkCommand command, String idempotencyKey) {
        return creation.create(owner, command, idempotencyKey);
    }

    /** hex SHA-256 of {@code normalizedUrl|alias|expiresAt}; absent parts are empty. */
    static String requestHash(String normalizedUrl, String alias, Instant expiresAt) {
        return LinkValidationService.requestHash(normalizedUrl, alias, expiresAt);
    }

    public List<Link> list(OwnerId owner) {
        return admin.list(owner);
    }

    /** See {@link LinkAdminService#get}. */
    public Link get(OwnerId owner, String code) {
        return admin.get(owner, code);
    }

    /** See {@link LinkAdminService#disable}. */
    public void disable(OwnerId owner, String code) {
        admin.disable(owner, code);
    }

    /** See {@link LinkResolutionService#resolve}. */
    public String resolve(String code) {
        return resolution.resolve(code);
    }

    /** See {@link LinkAnalyticsService#stats}. */
    public LinkStats stats(OwnerId owner, String code) {
        return analytics.stats(owner, code);
    }
}
