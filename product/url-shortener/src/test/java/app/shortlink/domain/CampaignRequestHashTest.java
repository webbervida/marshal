package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Idempotency request hash with and without campaign (ADR 0011) and campaign threading through creation. */
class CampaignRequestHashTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final Instant EXPIRY = Instant.parse("2027-01-01T00:00:00Z");
    private static final OwnerId ALICE = new OwnerId("alice");
    private static final String URL = "https://example.com/c";

    private final InMemoryLinkStore store = new InMemoryLinkStore();
    private final LinkValidationService validation = new LinkValidationService(
            new UrlPolicy("localhost", List.of("bit.ly")), new AliasPolicy(), new CampaignPolicy(true));
    private final LinkCreationService creation = new LinkCreationService(
            store, new CodeGenerator(new Random(3)), validation, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void hashWithoutCampaignIsUnchanged() {
        // the pre-campaign format: stored hashes of untagged requests must stay valid
        assertThat(LinkValidationService.requestHash(URL, "al", EXPIRY, null))
                .isEqualTo(Sha256.hex(URL + "|al|2027-01-01T00:00:00Z"))
                .isEqualTo(LinkValidationService.requestHash(URL, "al", EXPIRY));
        assertThat(LinkValidationService.requestHash(URL, null, null, null)).isEqualTo(Sha256.hex(URL + "||"));
    }

    @Test
    void hashWithCampaignAppendsIt() {
        assertThat(LinkValidationService.requestHash(URL, "al", EXPIRY, "Spring"))
                .isEqualTo(Sha256.hex(URL + "|al|2027-01-01T00:00:00Z|Spring"));
        assertThat(LinkValidationService.requestHash(URL, null, null, "x")).isEqualTo(Sha256.hex(URL + "|||x"));
        assertThat(LinkValidationService.requestHash(URL, null, null, "Spring"))
                .isNotEqualTo(LinkValidationService.requestHash(URL, null, null, "spring"))
                .isNotEqualTo(LinkValidationService.requestHash(URL, null, null, null));
    }

    @Test
    void sixArgClaimForCarriesTheCampaignHash() {
        assertThat(validation.claimFor(ALICE, "k1", URL, null, null, "c1"))
                .isEqualTo(new IdempotencyClaim(ALICE, "k1", Sha256.hex(URL + "|||c1")));
        assertThat(validation.claimFor(ALICE, "k1", URL, null, null, null))
                .isEqualTo(validation.claimFor(ALICE, "k1", URL, null, null));
        assertThat(validation.claimFor(ALICE, null, URL, null, null, "c1")).isNull();
    }

    @Test
    void validateCampaignUsesThePolicy() {
        assertThat(validation.validateCampaign(null)).isNull();
        assertThat(validation.validateCampaign("c-1")).isEqualTo("c-1");
        assertThatThrownBy(() -> validation.validateCampaign("a.b")).isInstanceOf(InvalidInputException.class);
        LinkValidationService defaults =
                new LinkValidationService(new UrlPolicy("localhost", List.of()), new AliasPolicy());
        assertThatThrownBy(() -> defaults.validateCampaign("x"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("campaign is not enabled");
    }

    @Test
    void createStoresTheCampaignOnGeneratedAndAliasLinks() {
        Link generated = creation.create(ALICE, new CreateLinkCommand(URL, null, null, "Spring"), null)
                .link();
        Link aliased = creation.create(ALICE, new CreateLinkCommand(URL, "MyAlias", null, "c2"), null)
                .link();

        assertThat(generated.campaign()).isEqualTo("Spring");
        assertThat(aliased.campaign()).isEqualTo("c2");
        assertThat(store.findByCode(generated.code())).contains(generated);
        assertThat(store.findByCode("MyAlias")).contains(aliased);
    }

    @Test
    void replayWithSameCampaignReturnsStoredLink() {
        CreateLinkCommand cmd = new CreateLinkCommand(URL, null, null, "c1");
        CreateLinkResult first = creation.create(ALICE, cmd, "k1");
        CreateLinkResult replay = creation.create(ALICE, cmd, "k1");

        assertThat(first.created()).isTrue();
        assertThat(replay.created()).isFalse();
        assertThat(replay.link()).isEqualTo(first.link());
        assertThat(replay.link().campaign()).isEqualTo("c1");
    }

    @Test
    void sameKeyWithDifferentOrAddedCampaignIsConflict() {
        creation.create(ALICE, new CreateLinkCommand(URL, null, null, "c1"), "k1");
        creation.create(ALICE, new CreateLinkCommand(URL, null, null, null), "k2");

        assertThatThrownBy(() -> creation.create(ALICE, new CreateLinkCommand(URL, null, null, "c2"), "k1"))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThatThrownBy(() -> creation.create(ALICE, new CreateLinkCommand(URL, null, null, null), "k1"))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThatThrownBy(() -> creation.create(ALICE, new CreateLinkCommand(URL, null, null, "c1"), "k2"))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void invalidCampaignCreatesNothing() {
        assertThatThrownBy(() -> creation.create(ALICE, new CreateLinkCommand(URL, "Alias2", null, ""), "k3"))
                .isInstanceOf(InvalidInputException.class);
        assertThat(store.findByOwner(ALICE)).isEmpty();
    }

    @Test
    void facadeWithOldConstructorsHasCampaignsOff() {
        LinkService service = new LinkService(
                store,
                new UrlPolicy("localhost", List.of()),
                new AliasPolicy(),
                new CodeGenerator(new Random(5)),
                new RecordingRedirectLookup(),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> service.create(ALICE, new CreateLinkCommand(URL, null, null, "x")))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("campaign is not enabled");
        assertThat(store.findByOwner(ALICE)).isEmpty();
    }
}
