package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

class LinkServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final OwnerId ALICE = new OwnerId("alice");
    private static final OwnerId BOB = new OwnerId("bob");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final FakeLinkStore store = new FakeLinkStore();
    private final RecordingLookup lookup = new RecordingLookup(store);
    private final LinkService service = new LinkService(
            store,
            new UrlPolicy("localhost", List.of("bit.ly")),
            new AliasPolicy(),
            new CodeGenerator(new Random(1)),
            lookup,
            clock);

    @Test
    void refusesOwnAndBlockedHosts() {
        assertInvalidAndNothingStored(new CreateLinkCommand("http://sub.localhost/x", null, null));
        assertInvalidAndNothingStored(new CreateLinkCommand("https://www.bit.ly/x", null, null));
    }

    @Test
    void createsLinkWithGeneratedCodeNormalizedUrlAndNoExpiry() {
        CreateLinkResult result = service.create(ALICE, new CreateLinkCommand("https://bücher.example/x", null, null));

        assertThat(result.created()).isTrue();
        Link link = result.link();
        assertThat(link.code()).matches("^[A-Za-z0-9]{7}$");
        assertThat(link.url()).isEqualTo("https://xn--bcher-kva.example/x");
        assertThat(link.owner()).isEqualTo(ALICE);
        assertThat(link.expiresAt()).isNull();
        assertThat(link.disabled()).isFalse();
        assertThat(link.createdAt()).isEqualTo(NOW);
        assertThat(store.findByCode(link.code())).contains(link);
    }

    @Test
    void acceptsFutureExpiresAt() {
        Link link = service.create(ALICE, new CreateLinkCommand("https://example.com", null, "2026-06-01T12:00:01Z"))
                .link();
        assertThat(link.expiresAt()).isEqualTo(Instant.parse("2026-06-01T12:00:01Z"));
    }

    @Test
    void truncatesExpiresAtToMicrosecondsSoReplayMatches() {
        CreateLinkCommand command =
                new CreateLinkCommand("https://example.com", null, "2099-01-01T00:00:00.123456789Z");
        CreateLinkResult first = service.create(ALICE, command, "k-micros");
        CreateLinkResult replay = service.create(ALICE, command, "k-micros");

        assertThat(first.link().expiresAt()).isEqualTo(Instant.parse("2099-01-01T00:00:00.123456Z"));
        assertThat(replay.created()).isFalse();
        assertThat(replay.link().expiresAt()).isEqualTo(first.link().expiresAt());
    }

    @Test
    void refusesExpiresAtEqualToNow() {
        assertInvalidAndNothingStored(new CreateLinkCommand("https://example.com", null, "2026-06-01T12:00:00Z"));
    }

    @Test
    void refusesExpiresAtInThePast() {
        assertInvalidAndNothingStored(new CreateLinkCommand("https://example.com", null, "2020-01-01T00:00:00Z"));
    }

    @Test
    void refusesMalformedExpiresAt() {
        assertInvalidAndNothingStored(new CreateLinkCommand("https://example.com", null, "not-a-date"));
        assertInvalidAndNothingStored(new CreateLinkCommand("https://example.com", null, "2027-12-31"));
        assertInvalidAndNothingStored(new CreateLinkCommand("https://example.com", null, ""));
    }

    @Test
    void refusesInvalidUrl() {
        assertInvalidAndNothingStored(new CreateLinkCommand(null, null, null));
        assertInvalidAndNothingStored(new CreateLinkCommand("ftp://example.com/x", null, null));
    }

    @Test
    void refusesInvalidAlias() {
        assertInvalidAndNothingStored(new CreateLinkCommand("https://example.com", "ab", null));
        assertInvalidAndNothingStored(new CreateLinkCommand("https://example.com", "admin", null));
    }

    @Test
    void usesAliasAsCode() {
        Link link = service.create(ALICE, new CreateLinkCommand("https://example.com", "MyLink1", null))
                .link();
        assertThat(link.code()).isEqualTo("MyLink1");
    }

    @Test
    void duplicateAliasIsTaken() {
        service.create(ALICE, new CreateLinkCommand("https://example.com/1", "taken", null));

        assertThatThrownBy(() -> service.create(BOB, new CreateLinkCommand("https://example.com/2", "taken", null)))
                .isInstanceOf(AliasTakenException.class);
        assertThat(store.findByCode("taken").orElseThrow().owner()).isEqualTo(ALICE);
    }

    @Test
    void retriesGeneratedCodeOnCollision() {
        store.collisionsToSimulate = LinkService.MAX_CODE_ATTEMPTS - 1;

        Link link = service.create(ALICE, new CreateLinkCommand("https://example.com", null, null))
                .link();

        assertThat(store.attemptedCodes).hasSize(LinkService.MAX_CODE_ATTEMPTS);
        assertThat(store.findByCode(link.code())).isPresent();
    }

    @Test
    void givesUpAfterMaxAttempts() {
        store.collisionsToSimulate = LinkService.MAX_CODE_ATTEMPTS;

        assertThatThrownBy(() -> service.create(ALICE, new CreateLinkCommand("https://example.com", null, null)))
                .isInstanceOf(CodeSpaceExhaustedException.class);
        assertThat(store.attemptedCodes).hasSize(LinkService.MAX_CODE_ATTEMPTS);
        assertThat(store.links).isEmpty();
    }

    @Test
    void sameIdempotencyKeyAndBodyReplaysTheStoredLink() {
        CreateLinkCommand cmd = new CreateLinkCommand("https://example.com/i", null, "2027-01-01T00:00:00Z");

        CreateLinkResult first = service.create(ALICE, cmd, "k1");
        CreateLinkResult second = service.create(ALICE, cmd, "k1");

        assertThat(first.created()).isTrue();
        assertThat(second.created()).isFalse();
        assertThat(second.link()).isEqualTo(first.link());
        assertThat(store.links).hasSize(1);
    }

    @Test
    void replayAfterExpiryReturnsTheStoredLink() {
        CreateLinkCommand cmd = new CreateLinkCommand("https://example.com/e", null, "2026-06-01T12:00:05Z");
        CreateLinkResult first = service.create(ALICE, cmd, "k-exp");
        LinkService later = new LinkService(
                store,
                new UrlPolicy("localhost", List.of("bit.ly")),
                new AliasPolicy(),
                new CodeGenerator(new Random(2)),
                lookup,
                Clock.fixed(NOW.plusSeconds(60), ZoneOffset.UTC));

        CreateLinkResult replay = later.create(ALICE, cmd, "k-exp");

        assertThat(replay.created()).isFalse();
        assertThat(replay.link()).isEqualTo(first.link());
        assertThatThrownBy(() -> later.create(ALICE, cmd, "k-new")).isInstanceOf(InvalidInputException.class);
        assertThat(store.links).hasSize(1);
    }

    @Test
    void refusesExpiresAtOutsideTheStorableRange() {
        assertInvalidAndNothingStored(
                new CreateLinkCommand("https://example.com", null, "+1000000000-12-31T23:59:59Z"));
        assertInvalidAndNothingStored(new CreateLinkCommand("https://example.com", null, "+300000-01-01T00:00:00Z"));
        assertInvalidAndNothingStored(new CreateLinkCommand("https://example.com", null, "+10000-01-01T00:00:00Z"));
        assertThat(service.create(ALICE, new CreateLinkCommand("https://example.com", null, "9999-12-31T23:59:59Z"))
                        .created())
                .isTrue();
    }

    @Test
    void replayMatchesOnTheNormalizedRequest() {
        CreateLinkResult first =
                service.create(ALICE, new CreateLinkCommand("https://bücher.example/x", "Alias_1", null), "k1");
        CreateLinkResult second =
                service.create(ALICE, new CreateLinkCommand("HTTPS://XN--BCHER-KVA.example/x", "Alias_1", null), "k1");

        assertThat(second.created()).isFalse();
        assertThat(second.link()).isEqualTo(first.link());
    }

    @Test
    void replayOfAnAliasRequestIsNotAliasTaken() {
        CreateLinkCommand cmd = new CreateLinkCommand("https://example.com/a", "myalias", null);
        service.create(ALICE, cmd, "k1");

        CreateLinkResult second = service.create(ALICE, cmd, "k1");

        assertThat(second.created()).isFalse();
        assertThat(second.link().code()).isEqualTo("myalias");
    }

    @Test
    void sameIdempotencyKeyWithDifferentUrlAliasOrExpiryIsConflict() {
        service.create(ALICE, new CreateLinkCommand("https://example.com/a", null, null), "k1");

        assertThatThrownBy(
                        () -> service.create(ALICE, new CreateLinkCommand("https://example.com/b", null, null), "k1"))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThatThrownBy(() ->
                        service.create(ALICE, new CreateLinkCommand("https://example.com/a", "other", null), "k1"))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThatThrownBy(() -> service.create(
                        ALICE, new CreateLinkCommand("https://example.com/a", null, "2027-01-01T00:00:00Z"), "k1"))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThat(store.links).hasSize(1);
    }

    @Test
    void idempotencyKeyIsScopedPerOwner() {
        CreateLinkCommand cmd = new CreateLinkCommand("https://example.com/s", null, null);

        CreateLinkResult a = service.create(ALICE, cmd, "shared");
        CreateLinkResult b = service.create(BOB, cmd, "shared");

        assertThat(a.created()).isTrue();
        assertThat(b.created()).isTrue();
        assertThat(b.link().code()).isNotEqualTo(a.link().code());
        assertThat(b.link().owner()).isEqualTo(BOB);
    }

    @Test
    void idempotencyKeyIsCaseSensitive() {
        CreateLinkCommand cmd = new CreateLinkCommand("https://example.com/c", null, null);

        service.create(ALICE, cmd, "Key");

        assertThat(service.create(ALICE, cmd, "key").created()).isTrue();
        assertThat(store.links).hasSize(2);
    }

    @Test
    void validationRunsBeforeTheIdempotencyLookup() {
        service.create(ALICE, new CreateLinkCommand("https://example.com/v", null, null), "k1");
        int lookups = store.idempotencyLookups;

        assertThatThrownBy(() -> service.create(ALICE, new CreateLinkCommand("ftp://example.com/v", null, null), "k1"))
                .isInstanceOf(InvalidInputException.class);
        assertThat(store.idempotencyLookups).isEqualTo(lookups);
    }

    @Test
    void idempotencyKeyOf255CharsIsAcceptedAndLongerOrBlankIsInvalid() {
        CreateLinkCommand cmd = new CreateLinkCommand("https://example.com/l", null, null);

        assertThat(service.create(ALICE, cmd, "k".repeat(255)).created()).isTrue();
        assertThatThrownBy(() -> service.create(ALICE, cmd, "k".repeat(256)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("255");
        assertThatThrownBy(() -> service.create(ALICE, cmd, " ")).isInstanceOf(InvalidInputException.class);
        assertThat(store.links).hasSize(1);
    }

    @Test
    void concurrentRequestWithSameKeyAndBodyIsReplayed() {
        CreateLinkCommand cmd = new CreateLinkCommand("https://example.com/race", null, null);
        Link winner = new Link("Winner1", ALICE, "https://example.com/race", null, false, NOW);
        store.beforeNextInsert = () -> store.storeConcurrently(
                winner,
                new IdempotencyClaim(ALICE, "k1", LinkService.requestHash("https://example.com/race", null, null)));

        CreateLinkResult result = service.create(ALICE, cmd, "k1");

        assertThat(result.created()).isFalse();
        assertThat(result.link()).isEqualTo(winner);
        assertThat(store.links).containsOnlyKeys("Winner1");
    }

    @Test
    void concurrentRequestWithSameKeyAndOtherBodyIsConflict() {
        Link winner = new Link("Winner2", ALICE, "https://example.com/other", null, false, NOW);
        store.beforeNextInsert = () -> store.storeConcurrently(
                winner,
                new IdempotencyClaim(ALICE, "k1", LinkService.requestHash("https://example.com/other", null, null)));

        assertThatThrownBy(() ->
                        service.create(ALICE, new CreateLinkCommand("https://example.com/mine", null, null), "k1"))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThat(store.links).containsOnlyKeys("Winner2");
    }

    @Test
    void concurrentAliasRequestWithSameKeyAndBodyIsReplayedNotAliasTaken() {
        Link winner = new Link("racealias", ALICE, "https://example.com/ra", null, false, NOW);
        store.beforeNextInsert = () -> store.storeConcurrently(
                winner,
                new IdempotencyClaim(
                        ALICE, "k1", LinkService.requestHash("https://example.com/ra", "racealias", null)));

        CreateLinkResult result =
                service.create(ALICE, new CreateLinkCommand("https://example.com/ra", "racealias", null), "k1");

        assertThat(result.created()).isFalse();
        assertThat(result.link()).isEqualTo(winner);
    }

    @Test
    void aliasTakenByAnotherRequestWithAKeyIsStillAliasTaken() {
        service.create(BOB, new CreateLinkCommand("https://example.com/b", "shared1", null));

        assertThatThrownBy(() ->
                        service.create(ALICE, new CreateLinkCommand("https://example.com/a", "shared1", null), "k1"))
                .isInstanceOf(AliasTakenException.class);
        assertThat(store.idempotency).isEmpty();
    }

    @Test
    void requestHashIsSha256OfUrlAliasAndExpiry() {
        assertThat(LinkService.requestHash("https://e.com", "al", Instant.parse("2027-01-01T00:00:00Z")))
                .isEqualTo(Sha256.hex("https://e.com|al|2027-01-01T00:00:00Z"));
        assertThat(LinkService.requestHash("https://e.com", null, null)).isEqualTo(Sha256.hex("https://e.com||"));
    }

    @Test
    void listReturnsOnlyTheOwnersLinks() {
        Link a1 = create(ALICE, "https://example.com/a1");
        Link a2 = create(ALICE, "https://example.com/a2");
        create(BOB, "https://example.com/b");

        assertThat(service.list(ALICE)).containsExactly(a1, a2);
    }

    @Test
    void getReturnsTheOwnersLink() {
        Link link = create(ALICE, "https://example.com");
        assertThat(service.get(ALICE, link.code())).isEqualTo(link);
    }

    @Test
    void getUnknownIsNotFound() {
        assertThatThrownBy(() -> service.get(ALICE, "nope123")).isInstanceOf(LinkNotFoundException.class);
    }

    @Test
    void getOtherOwnersLinkIsForbidden() {
        Link link = create(ALICE, "https://example.com");
        assertThatThrownBy(() -> service.get(BOB, link.code())).isInstanceOf(NotOwnerException.class);
    }

    @Test
    void disableMarksTheLinkDisabledAndIsIdempotent() {
        Link link = create(ALICE, "https://example.com");

        service.disable(ALICE, link.code());
        service.disable(ALICE, link.code());

        assertThat(service.get(ALICE, link.code()).disabled()).isTrue();
    }

    @Test
    void disableEvictsTheRedirectLookupAfterTheUpdate() {
        Link link = create(ALICE, "https://example.com");

        service.disable(ALICE, link.code());

        assertThat(lookup.evicted).containsExactly(link.code());
        assertThat(lookup.disabledAtEviction).containsExactly(true);
    }

    @Test
    void disableOfAnAlreadyDisabledLinkStillEvicts() {
        Link link = create(ALICE, "https://example.com");
        service.disable(ALICE, link.code());

        service.disable(ALICE, link.code());

        assertThat(lookup.evicted).containsExactly(link.code(), link.code());
    }

    @Test
    void disableByOtherOwnerIsForbiddenAndChangesNothing() {
        Link link = create(ALICE, "https://example.com");

        assertThatThrownBy(() -> service.disable(BOB, link.code())).isInstanceOf(NotOwnerException.class);
        assertThat(service.get(ALICE, link.code()).disabled()).isFalse();
        assertThat(lookup.evicted).isEmpty();
    }

    @Test
    void disableUnknownIsNotFound() {
        assertThatThrownBy(() -> service.disable(ALICE, "nope123")).isInstanceOf(LinkNotFoundException.class);
        assertThat(lookup.evicted).isEmpty();
    }

    private Link create(OwnerId owner, String url) {
        return service.create(owner, new CreateLinkCommand(url, null, null)).link();
    }

    private void assertInvalidAndNothingStored(CreateLinkCommand command) {
        assertThatThrownBy(() -> service.create(ALICE, command)).isInstanceOf(InvalidInputException.class);
        assertThat(store.links).isEmpty();
    }

    /** Records evictions and whether the store already showed the link disabled at that moment. */
    private static final class RecordingLookup implements RedirectLookup {
        final FakeLinkStore store;
        final List<String> evicted = new ArrayList<>();
        final List<Boolean> disabledAtEviction = new ArrayList<>();

        RecordingLookup(FakeLinkStore store) {
            this.store = store;
        }

        @Override
        public Optional<Link> find(String code) {
            return store.findByCode(code);
        }

        @Override
        public void evict(String code) {
            evicted.add(code);
            disabledAtEviction.add(store.findByCode(code).map(Link::disabled).orElse(false));
        }
    }

    /**
     * In-memory LinkStore; can simulate generated-code collisions and a concurrent request that stores the same
     * Idempotency-Key between the lookup and the insert.
     */
    private static final class FakeLinkStore implements LinkStore {
        final Map<String, Link> links = new LinkedHashMap<>();
        final Map<String, IdempotentCreate> idempotency = new LinkedHashMap<>();
        final List<String> attemptedCodes = new ArrayList<>();
        int collisionsToSimulate;
        int idempotencyLookups;
        /** Runs once, inside the next insert, before the insert itself (simulates a racing request). */
        Runnable beforeNextInsert;

        @Override
        public InsertOutcome insert(Link link, IdempotencyClaim claim) {
            if (beforeNextInsert != null) {
                Runnable race = beforeNextInsert;
                beforeNextInsert = null;
                race.run();
            }
            attemptedCodes.add(link.code());
            if (collisionsToSimulate > 0) {
                collisionsToSimulate--;
                return InsertOutcome.CODE_TAKEN;
            }
            if (links.containsKey(link.code())) {
                return InsertOutcome.CODE_TAKEN;
            }
            if (claim != null && idempotency.containsKey(idemKey(claim.owner(), claim.key()))) {
                return InsertOutcome.IDEMPOTENCY_KEY_TAKEN;
            }
            links.put(link.code(), link);
            if (claim != null) {
                idempotency.put(idemKey(claim.owner(), claim.key()), new IdempotentCreate(claim.requestHash(), link));
            }
            return InsertOutcome.INSERTED;
        }

        /** Stores a link plus key directly, as a concurrent request would. */
        void storeConcurrently(Link link, IdempotencyClaim claim) {
            links.put(link.code(), link);
            idempotency.put(idemKey(claim.owner(), claim.key()), new IdempotentCreate(claim.requestHash(), link));
        }

        @Override
        public Optional<IdempotentCreate> findIdempotent(OwnerId owner, String idempotencyKey) {
            idempotencyLookups++;
            return Optional.ofNullable(idempotency.get(idemKey(owner, idempotencyKey)));
        }

        private static String idemKey(OwnerId owner, String key) {
            return owner.value() + "\u0000" + key;
        }

        @Override
        public Optional<Link> findByCode(String code) {
            return Optional.ofNullable(links.get(code));
        }

        @Override
        public List<Link> findByOwner(OwnerId owner) {
            return links.values().stream()
                    .filter(l -> l.isOwnedBy(owner))
                    .sorted(Comparator.comparing(Link::createdAt))
                    .toList();
        }

        @Override
        public void disable(String code) {
            links.computeIfPresent(
                    code, (c, l) -> new Link(l.code(), l.owner(), l.url(), l.expiresAt(), true, l.createdAt()));
        }
    }
}
