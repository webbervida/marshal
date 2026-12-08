package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.shortlink.domain.LinkStore.InsertOutcome;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class LinkCreationServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final OwnerId ALICE = new OwnerId("alice");
    private static final OwnerId BOB = new OwnerId("bob");
    private static final String URL = "https://example.com/x";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final InMemoryLinkStore store = new InMemoryLinkStore();
    private final LinkValidationService validation =
            new LinkValidationService(new UrlPolicy("localhost", List.of("bit.ly")), new AliasPolicy());
    private final LinkCreationService service =
            new LinkCreationService(store, new CodeGenerator(new Random(7)), validation, clock);

    @Test
    void constructorRefusesNulls() {
        CodeGenerator gen = new CodeGenerator(new Random(1));
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkCreationService(null, gen, validation, clock))
                .withMessage("store");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkCreationService(store, null, validation, clock))
                .withMessage("codeGenerator");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkCreationService(store, gen, null, clock))
                .withMessage("validation");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkCreationService(store, gen, validation, null))
                .withMessage("clock");
    }

    @Test
    void refusesNullOwnerAndCommand() {
        assertThatNullPointerException()
                .isThrownBy(() -> service.create(null, cmd(URL, null, null), null))
                .withMessage("owner");
        assertThatNullPointerException()
                .isThrownBy(() -> service.create(ALICE, null, null))
                .withMessage("command");
    }

    @Test
    void createsGeneratedLinkWithNormalizedUrlFromTheGenerator() {
        CodeGenerator expected = new CodeGenerator(new Random(7));

        CreateLinkResult result =
                service.create(ALICE, cmd("https://bücher.example/x", null, "2026-06-01T12:00:00.000001Z"), null);

        assertThat(result.created()).isTrue();
        assertThat(result.link())
                .isEqualTo(new Link(
                        expected.next(), ALICE, "https://xn--bcher-kva.example/x", NOW.plusNanos(1000), false, NOW));
        assertThat(store.links).containsValue(result.link());
        assertThat(store.attemptedClaims).containsExactly((IdempotencyClaim) null);
        assertThat(store.idempotencyLookups).isZero();
    }

    @Test
    void createsAliasLinkWithTheClaim() {
        CreateLinkResult result = service.create(ALICE, cmd(URL, "MyAlias", null), "k1");

        assertThat(result.created()).isTrue();
        assertThat(result.link()).isEqualTo(new Link("MyAlias", ALICE, URL, null, false, NOW));
        assertThat(store.attemptedClaims)
                .containsExactly(
                        new IdempotencyClaim(ALICE, "k1", LinkValidationService.requestHash(URL, "MyAlias", null)));
        assertThat(store.idempotencyLookups).isEqualTo(1);
    }

    @Test
    void expiresAtEqualToNowIsRefusedBeforeAnyInsert() {
        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, null, NOW.toString()), null))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("expiresAt must be in the future");
        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, "MyAlias", NOW.toString()), null))
                .isInstanceOf(InvalidInputException.class);
        assertThat(store.attempted).isEmpty();
    }

    @Test
    void formatValidationRunsBeforeTheIdempotencyLookup() {
        assertThatThrownBy(() -> service.create(ALICE, cmd("ftp://example.com", null, null), "k1"))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, "ab", null), "k1"))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, null, "garbage"), "k1"))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, null, null), " "))
                .isInstanceOf(InvalidInputException.class);
        assertThat(store.idempotencyLookups).isZero();
        assertThat(store.attempted).isEmpty();
    }

    @Test
    void replayOfTheSameRequestReturnsTheStoredLinkNotCreated() {
        Link stored = new Link("Stored1", ALICE, URL, null, false, NOW.minusSeconds(60));
        store.putIdempotent(ALICE, "k1", LinkValidationService.requestHash(URL, null, null), stored);

        CreateLinkResult result = service.create(ALICE, cmd(URL, null, null), "k1");

        assertThat(result.created()).isFalse();
        assertThat(result.link()).isSameAs(stored);
        assertThat(store.attempted).isEmpty();
    }

    @Test
    void replayWithADifferentRequestIsAConflict() {
        Link stored = new Link("Stored1", ALICE, URL, null, false, NOW);
        store.putIdempotent(ALICE, "k1", LinkValidationService.requestHash(URL, null, null), stored);

        assertThatThrownBy(() -> service.create(ALICE, cmd("https://example.com/other", null, null), "k1"))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThat(store.attempted).isEmpty();
    }

    @Test
    void replayAfterExpiryStillReturnsTheStoredLink() {
        Instant past = NOW.minusSeconds(5);
        Link stored = new Link("Expired", ALICE, URL, past, false, NOW.minusSeconds(60));
        store.putIdempotent(ALICE, "k1", LinkValidationService.requestHash(URL, null, past), stored);

        CreateLinkResult result = service.create(ALICE, cmd(URL, null, past.toString()), "k1");

        assertThat(result.created()).isFalse();
        assertThat(result.link()).isSameAs(stored);
        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, null, past.toString()), "k2"))
                .isInstanceOf(InvalidInputException.class);
        assertThat(store.attempted).isEmpty();
    }

    @Test
    void takenAliasWithoutKeyIsAliasTaken() {
        store.put(new Link("taken1", BOB, URL, null, false, NOW));

        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, "taken1", null), null))
                .isInstanceOf(AliasTakenException.class);
        assertThat(store.attempted).hasSize(1);
        assertThat(store.idempotencyLookups).isZero();
    }

    @Test
    void takenAliasWithAKeyNotStoredIsAliasTakenAfterASecondLookup() {
        store.put(new Link("taken1", BOB, URL, null, false, NOW));

        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, "taken1", null), "k1"))
                .isInstanceOf(AliasTakenException.class);
        assertThat(store.attempted).hasSize(1);
        assertThat(store.idempotencyLookups).isEqualTo(2);
    }

    @Test
    void aliasTakenByAConcurrentSameKeyRequestIsReplayed() {
        Link winner = new Link("race1", ALICE, URL, null, false, NOW);
        store.beforeNextInsert =
                () -> store.putIdempotent(ALICE, "k1", LinkValidationService.requestHash(URL, "race1", null), winner);

        CreateLinkResult result = service.create(ALICE, cmd(URL, "race1", null), "k1");

        assertThat(result.created()).isFalse();
        assertThat(result.link()).isSameAs(winner);
        assertThat(store.attempted).hasSize(1);
    }

    @Test
    void aliasTakenByAConcurrentSameKeyOtherBodyRequestIsAConflict() {
        Link winner = new Link("race1", ALICE, "https://example.com/other", null, false, NOW);
        store.beforeNextInsert = () -> store.putIdempotent(
                ALICE, "k1", LinkValidationService.requestHash("https://example.com/other", "race1", null), winner);

        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, "race1", null), "k1"))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void aliasInsertLosingTheKeyRaceReplaysTheWinner() {
        Link winner = new Link("Other12", ALICE, URL, null, false, NOW);
        store.beforeNextInsert =
                () -> store.putIdempotent(ALICE, "k1", LinkValidationService.requestHash(URL, "MyAlias", null), winner);

        CreateLinkResult result = service.create(ALICE, cmd(URL, "MyAlias", null), "k1");

        assertThat(result.created()).isFalse();
        assertThat(result.link()).isSameAs(winner);
        assertThat(store.idempotencyLookups).isEqualTo(2);
        assertThat(store.links).doesNotContainKey("MyAlias");
    }

    @Test
    void generatedInsertLosingTheKeyRaceReplaysTheWinner() {
        Link winner = new Link("Other12", ALICE, URL, null, false, NOW);
        store.beforeNextInsert =
                () -> store.putIdempotent(ALICE, "k1", LinkValidationService.requestHash(URL, null, null), winner);

        CreateLinkResult result = service.create(ALICE, cmd(URL, null, null), "k1");

        assertThat(result.created()).isFalse();
        assertThat(result.link()).isSameAs(winner);
        assertThat(store.attempted).hasSize(1);
        assertThat(store.idempotencyLookups).isEqualTo(2);
    }

    @Test
    void generatedCodeIsRetriedOnCollision() {
        for (int i = 0; i < 4; i++) {
            store.forcedOutcomes.add(InsertOutcome.CODE_TAKEN);
        }

        CreateLinkResult result = service.create(ALICE, cmd(URL, null, null), null);

        assertThat(result.created()).isTrue();
        assertThat(store.attempted).hasSize(5);
        assertThat(store.attempted.stream().map(Link::code).distinct()).hasSize(5);
        assertThat(result.link()).isSameAs(store.attempted.get(4));
    }

    @Test
    void generatedCodeGivesUpAfterExactlyFiveAttempts() {
        store.alwaysOutcome = InsertOutcome.CODE_TAKEN;

        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, null, null), null))
                .isInstanceOf(CodeSpaceExhaustedException.class)
                .hasMessage("Could not generate a free code after 5 attempts");
        assertThat(store.attempted).hasSize(5);
        assertThat(LinkCreationService.MAX_CODE_ATTEMPTS).isEqualTo(5);
    }

    @Test
    void generatedKeyTakenWithoutStoredKeyGivesUpAfterThreeRounds() {
        store.alwaysOutcome = InsertOutcome.IDEMPOTENCY_KEY_TAKEN;

        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, null, null), "k1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Idempotency-Key could not be resolved");
        assertThat(store.idempotencyLookups).isEqualTo(3);
        assertThat(store.attempted).hasSize(3);
    }

    @Test
    void aliasKeyTakenWithoutStoredKeyGivesUpAfterThreeRounds() {
        store.alwaysOutcome = InsertOutcome.IDEMPOTENCY_KEY_TAKEN;

        assertThatThrownBy(() -> service.create(ALICE, cmd(URL, "MyAlias", null), "k1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Idempotency-Key could not be resolved");
        assertThat(store.idempotencyLookups).isEqualTo(3);
        assertThat(store.attempted).hasSize(3);
    }

    @Test
    void keyTakenOnceThenInsertedSucceedsInTheSecondRound() {
        store.forcedOutcomes.add(InsertOutcome.IDEMPOTENCY_KEY_TAKEN);

        CreateLinkResult result = service.create(ALICE, cmd(URL, null, null), "k1");

        assertThat(result.created()).isTrue();
        assertThat(store.idempotencyLookups).isEqualTo(2);
        assertThat(store.attempted).hasSize(2);
    }

    @Test
    void storedKeyIsScopedPerOwner() {
        CreateLinkResult a = service.create(ALICE, cmd(URL, null, null), "shared");
        CreateLinkResult b = service.create(BOB, cmd(URL, null, null), "shared");
        CreateLinkResult again = service.create(ALICE, cmd(URL, null, null), "shared");

        assertThat(a.created()).isTrue();
        assertThat(b.created()).isTrue();
        assertThat(b.link().owner()).isEqualTo(BOB);
        assertThat(again.created()).isFalse();
        assertThat(again.link()).isEqualTo(a.link());
    }

    private static CreateLinkCommand cmd(String url, String alias, String expiresAt) {
        return new CreateLinkCommand(url, alias, expiresAt);
    }
}
