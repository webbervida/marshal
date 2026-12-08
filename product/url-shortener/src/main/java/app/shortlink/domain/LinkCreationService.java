package app.shortlink.domain;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** Link creation: idempotent replay, alias insert and generated-code insert with retry. */
public final class LinkCreationService {

    /** Attempts at finding a free generated code before giving up (503). */
    public static final int MAX_CODE_ATTEMPTS = 5;

    /** Lookup/insert rounds when concurrent requests race for the same Idempotency-Key. */
    static final int MAX_IDEMPOTENCY_ROUNDS = 3;

    private final LinkStore store;
    private final CodeGenerator codeGenerator;
    private final LinkValidationService validation;
    private final Clock clock;

    public LinkCreationService(
            LinkStore store, CodeGenerator codeGenerator, LinkValidationService validation, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.codeGenerator = Objects.requireNonNull(codeGenerator, "codeGenerator");
        this.validation = Objects.requireNonNull(validation, "validation");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Creates a link. With an Idempotency-Key (scoped per owner): a replay of the same normalized request returns
     * the stored link with {@code created=false}; a different request throws {@link IdempotencyConflictException}.
     * Format validation runs first, so malformed input is a 400 even for a known key. The "expiresAt in the future"
     * rule applies only when a new link is inserted: an identical replay after expiry still returns the stored link.
     *
     * @param idempotencyKey the Idempotency-Key header, or null when absent
     */
    public CreateLinkResult create(OwnerId owner, CreateLinkCommand command, String idempotencyKey) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(command, "command");
        String url = validation.normalizeUrl(command.url());
        String alias = validation.validateAlias(command.alias());
        String campaign = validation.validateCampaign(command.campaign());
        Instant now = clock.instant();
        Instant expiresAt = validation.parseExpiresAt(command.expiresAt());
        IdempotencyClaim claim = validation.claimFor(owner, idempotencyKey, url, alias, expiresAt, campaign);

        for (int round = 0; round < MAX_IDEMPOTENCY_ROUNDS; round++) {
            if (claim != null) {
                Optional<CreateLinkResult> replay = replay(claim);
                if (replay.isPresent()) {
                    return replay.get();
                }
            }
            // Only a new link must expire in the future; a replay creates nothing and returns the stored link.
            validation.requireFuture(expiresAt, now);
            Optional<CreateLinkResult> inserted = alias != null
                    ? insertAlias(new Link(alias, owner, url, expiresAt, false, now, campaign), claim)
                    : insertGenerated(owner, url, expiresAt, now, campaign, claim);
            if (inserted.isPresent()) {
                return inserted.get();
            }
            // A concurrent request stored the same Idempotency-Key first: look it up again.
        }
        throw new IllegalStateException("Idempotency-Key could not be resolved");
    }

    private Optional<CreateLinkResult> replay(IdempotencyClaim claim) {
        return store.findIdempotent(claim.owner(), claim.key()).map(stored -> {
            if (!stored.requestHash().equals(claim.requestHash())) {
                throw new IdempotencyConflictException();
            }
            return new CreateLinkResult(stored.link(), false);
        });
    }

    /** Empty when the Idempotency-Key was taken concurrently. */
    private Optional<CreateLinkResult> insertAlias(Link link, IdempotencyClaim claim) {
        return switch (store.insert(link, claim)) {
            case INSERTED -> Optional.of(new CreateLinkResult(link, true));
            case IDEMPOTENCY_KEY_TAKEN -> Optional.empty();
            case CODE_TAKEN -> {
                // The alias may have been taken by a concurrent request with the same key: replay it if so.
                if (claim != null) {
                    Optional<CreateLinkResult> replay = replay(claim);
                    if (replay.isPresent()) {
                        yield replay;
                    }
                }
                throw new AliasTakenException();
            }
        };
    }

    /** Empty when the Idempotency-Key was taken concurrently. */
    private Optional<CreateLinkResult> insertGenerated(
            OwnerId owner, String url, Instant expiresAt, Instant now, String campaign, IdempotencyClaim claim) {
        for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
            Link link = new Link(codeGenerator.next(), owner, url, expiresAt, false, now, campaign);
            switch (store.insert(link, claim)) {
                case INSERTED -> {
                    return Optional.of(new CreateLinkResult(link, true));
                }
                case IDEMPOTENCY_KEY_TAKEN -> {
                    return Optional.empty();
                }
                case CODE_TAKEN -> {
                    // collision with an existing code: try another one
                }
            }
        }
        throw new CodeSpaceExhaustedException(MAX_CODE_ATTEMPTS);
    }
}
