package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class LinkValidationServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final OwnerId ALICE = new OwnerId("alice");
    private static final String RANGE_MESSAGE = "expiresAt must be between year 0001 and year 9999 (UTC)";

    private final LinkValidationService validation =
            new LinkValidationService(new UrlPolicy("localhost", List.of("bit.ly")), new AliasPolicy());

    @Test
    void constructorRefusesNullPolicies() {
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkValidationService(null, new AliasPolicy()))
                .withMessage("urlPolicy");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkValidationService(new UrlPolicy("localhost", List.of()), null))
                .withMessage("aliasPolicy");
    }

    @Test
    void normalizeUrlUsesTheUrlPolicy() {
        assertThat(validation.normalizeUrl("https://bücher.example/x")).isEqualTo("https://xn--bcher-kva.example/x");
        assertThatThrownBy(() -> validation.normalizeUrl("ftp://example.com/x"))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> validation.normalizeUrl("https://bit.ly/x")).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void validateAliasPassesNullAndChecksTheRest() {
        assertThat(validation.validateAlias(null)).isNull();
        assertThat(validation.validateAlias("MyLink1")).isEqualTo("MyLink1");
        assertThatThrownBy(() -> validation.validateAlias("ab"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("alias must be 3-32 characters of [A-Za-z0-9_-]");
        assertThatThrownBy(() -> validation.validateAlias("admin"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("alias is a reserved word");
    }

    @Test
    void parseExpiresAtOfNullIsNoExpiry() {
        assertThat(validation.parseExpiresAt(null)).isNull();
    }

    @Test
    void parseExpiresAtTruncatesToMicroseconds() {
        assertThat(validation.parseExpiresAt("2099-01-01T00:00:00.123456789Z"))
                .isEqualTo(Instant.parse("2099-01-01T00:00:00.123456Z"));
        assertThat(validation.parseExpiresAt("2099-01-01T00:00:00Z")).isEqualTo(Instant.parse("2099-01-01T00:00:00Z"));
    }

    @Test
    void parseExpiresAtRefusesNonIsoInput() {
        for (String raw : List.of("tomorrow", "2099-01-01", "", "2099-01-01T00:00:00")) {
            assertThatThrownBy(() -> validation.parseExpiresAt(raw))
                    .isInstanceOf(InvalidInputException.class)
                    .hasMessage("expiresAt must be an ISO-8601 instant, e.g. 2026-12-31T23:59:59Z");
        }
    }

    @Test
    void parseExpiresAtAcceptsTheInclusiveBounds() {
        assertThat(validation.parseExpiresAt("0001-01-01T00:00:00Z")).isEqualTo(LinkValidationService.MIN_EXPIRES_AT);
        assertThat(validation.parseExpiresAt("9999-12-31T23:59:59.999999Z"))
                .isEqualTo(LinkValidationService.MAX_EXPIRES_AT);
        // Truncation happens before the range check: sub-microsecond digits above MAX are still MAX.
        assertThat(validation.parseExpiresAt("9999-12-31T23:59:59.999999999Z"))
                .isEqualTo(LinkValidationService.MAX_EXPIRES_AT);
    }

    @Test
    void parseExpiresAtRefusesOneMicrosecondOutsideTheBounds() {
        assertThatThrownBy(() -> validation.parseExpiresAt("0000-12-31T23:59:59.999999Z"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage(RANGE_MESSAGE);
        assertThatThrownBy(() -> validation.parseExpiresAt("+10000-01-01T00:00:00Z"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage(RANGE_MESSAGE);
        assertThatThrownBy(() -> validation.parseExpiresAt("+1000000000-12-31T23:59:59Z"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage(RANGE_MESSAGE);
    }

    @Test
    void boundsAreYear0001AndYear9999() {
        assertThat(LinkValidationService.MIN_EXPIRES_AT).isEqualTo(Instant.parse("0001-01-01T00:00:00Z"));
        assertThat(LinkValidationService.MAX_EXPIRES_AT).isEqualTo(Instant.parse("9999-12-31T23:59:59.999999Z"));
    }

    @Test
    void requireFutureRefusesNowAndThePast() {
        assertThatThrownBy(() -> validation.requireFuture(NOW, NOW))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("expiresAt must be in the future");
        assertThatThrownBy(() -> validation.requireFuture(NOW.minusNanos(1000), NOW))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("expiresAt must be in the future");
    }

    @Test
    void requireFutureAcceptsOneMicrosecondLaterAndNoExpiry() {
        validation.requireFuture(NOW.plusNanos(1000), NOW);
        validation.requireFuture(null, NOW);
    }

    @Test
    void idempotencyKeyOf255CharactersIsAccepted() {
        String key = "k".repeat(255);
        assertThat(validation.validateIdempotencyKey(key)).isSameAs(key);
        assertThat(validation.validateIdempotencyKey("a")).isEqualTo("a");
    }

    @Test
    void idempotencyKeyOf256CharactersIsRefused() {
        assertThatThrownBy(() -> validation.validateIdempotencyKey("k".repeat(256)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("Idempotency-Key must be at most 255 characters");
    }

    @Test
    void blankIdempotencyKeyIsRefused() {
        for (String key : List.of("", " ", "\t ")) {
            assertThatThrownBy(() -> validation.validateIdempotencyKey(key))
                    .isInstanceOf(InvalidInputException.class)
                    .hasMessage("Idempotency-Key must not be blank");
        }
    }

    @Test
    void maxIdempotencyKeyLengthIs255() {
        assertThat(LinkValidationService.MAX_IDEMPOTENCY_KEY_LENGTH).isEqualTo(255);
    }

    @Test
    void claimForWithoutKeyIsNull() {
        assertThat(validation.claimFor(ALICE, null, "https://e.com", "al", NOW)).isNull();
    }

    @Test
    void claimForCarriesOwnerKeyAndRequestHash() {
        IdempotencyClaim claim = validation.claimFor(ALICE, "k1", "https://e.com", "al", NOW);

        assertThat(claim).isEqualTo(new IdempotencyClaim(ALICE, "k1", Sha256.hex("https://e.com|al|" + NOW)));
    }

    @Test
    void claimForValidatesTheKey() {
        assertThatThrownBy(() -> validation.claimFor(ALICE, " ", "https://e.com", null, null))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("Idempotency-Key must not be blank");
        assertThatThrownBy(() -> validation.claimFor(ALICE, "k".repeat(256), "https://e.com", null, null))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("Idempotency-Key must be at most 255 characters");
    }

    @Test
    void constructorRefusesNullCampaignPolicy() {
        assertThatNullPointerException()
                .isThrownBy(
                        () -> new LinkValidationService(new UrlPolicy("localhost", List.of()), new AliasPolicy(), null))
                .withMessage("campaignPolicy");
    }

    @Test
    void idempotencyKeyLengthIsCountedInCharactersAndPaddingCounts() {
        String padded = "k" + " ".repeat(254);
        assertThat(padded).hasSize(255);
        assertThat(validation.validateIdempotencyKey(padded)).isSameAs(padded);

        String unicode = "é".repeat(255);
        assertThat(validation.validateIdempotencyKey(unicode)).isSameAs(unicode);

        assertThatThrownBy(() -> validation.validateIdempotencyKey("é".repeat(256)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("Idempotency-Key must be at most 255 characters");
        assertThatThrownBy(() -> validation.validateIdempotencyKey(padded + "k"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("Idempotency-Key must be at most 255 characters");
    }

    @Test
    void blankIdempotencyKeyOfMaximumLengthIsRefusedAsBlank() {
        assertThatThrownBy(() -> validation.validateIdempotencyKey(" ".repeat(255)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("Idempotency-Key must not be blank");
    }

    @Test
    void claimForAcceptsAKeyOf255Characters() {
        String key = "q".repeat(255);
        IdempotencyClaim claim = validation.claimFor(ALICE, key, "https://e.com", null, null);

        assertThat(claim).isEqualTo(new IdempotencyClaim(ALICE, key, Sha256.hex("https://e.com||")));
        assertThat(claim.key()).hasSize(255);
    }

    @Test
    void claimForWithoutKeyIsNullWhateverTheRestOfTheRequest() {
        assertThat(validation.claimFor(ALICE, null, "https://e.com", null, null))
                .isNull();
        assertThat(validation.claimFor(ALICE, null, "https://e.com", "al", NOW, "c1"))
                .isNull();
    }

    @Test
    void validateAliasAndCampaignOfNullAreNullWithDefaultPolicies() {
        assertThat(validation.validateAlias(null)).isNull();
        assertThat(validation.validateCampaign(null)).isNull();
    }

    @Test
    void requestHashJoinsUrlAliasAndExpiryWithPipes() {
        assertThat(LinkValidationService.requestHash("https://e.com", "al", Instant.parse("2027-01-01T00:00:00Z")))
                .isEqualTo(Sha256.hex("https://e.com|al|2027-01-01T00:00:00Z"));
    }

    @Test
    void requestHashLeavesAbsentPartsEmpty() {
        assertThat(LinkValidationService.requestHash("https://e.com", null, null))
                .isEqualTo(Sha256.hex("https://e.com||"));
        assertThat(LinkValidationService.requestHash("https://e.com", "al", null))
                .isEqualTo(Sha256.hex("https://e.com|al|"));
        assertThat(LinkValidationService.requestHash("https://e.com", null, Instant.parse("2027-01-01T00:00:00Z")))
                .isEqualTo(Sha256.hex("https://e.com||2027-01-01T00:00:00Z"));
    }
}
