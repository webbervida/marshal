package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class LinkTest {

    private static final Instant CREATED = Instant.parse("2026-06-01T12:00:00Z");
    private static final Instant EXPIRES = Instant.parse("2027-01-01T00:00:00Z");
    private static final OwnerId ALICE = new OwnerId("alice");

    @Test
    void isOwnedByComparesOwners() {
        Link link = new Link("lnk0001", ALICE, "https://e.com", null, false, CREATED);

        assertThat(link.isOwnedBy(new OwnerId("alice"))).isTrue();
        assertThat(link.isOwnedBy(new OwnerId("bob"))).isFalse();
        assertThat(link.isOwnedBy(null)).isFalse();
    }

    @Test
    void sixArgumentConstructorHasNoCampaign() {
        assertThat(new Link("lnk0002", ALICE, "https://e.com", EXPIRES, true, CREATED).campaign())
                .isNull();
    }

    @Test
    void withCampaignChangesOnlyTheCampaign() {
        Link link = new Link("lnk0003", ALICE, "https://e.com/x", EXPIRES, true, CREATED);

        Link tagged = link.withCampaign("Spring");

        assertThat(tagged).isEqualTo(new Link("lnk0003", ALICE, "https://e.com/x", EXPIRES, true, CREATED, "Spring"));
        assertThat(tagged.withCampaign(null)).isEqualTo(link);
        assertThat(link.campaign()).isNull();
    }

    @Test
    void isOwnedByIsCaseSensitive() {
        Link link = new Link("lnk0007", ALICE, "https://e.com", null, false, CREATED);

        assertThat(link.isOwnedBy(new OwnerId("Alice"))).isFalse();
        assertThat(link.isOwnedBy(ALICE)).isTrue();
    }

    @Test
    void expiryAndDisabledStateAreKept() {
        Link live = new Link("lnk0008", ALICE, "https://e.com/a", null, false, CREATED);
        Link expiringDisabled = new Link("lnk0009", ALICE, "https://e.com/b", EXPIRES, true, CREATED, "c1");

        assertThat(live.expiresAt()).isNull();
        assertThat(live.disabled()).isFalse();
        assertThat(expiringDisabled.expiresAt()).isEqualTo(EXPIRES);
        assertThat(expiringDisabled.disabled()).isTrue();
        assertThat(expiringDisabled.createdAt()).isEqualTo(CREATED);
        assertThat(expiringDisabled.campaign()).isEqualTo("c1");
    }

    @Test
    void withCampaignKeepsEveryOtherFieldAndReturnsANewLink() {
        Link link = new Link("lnk0010", ALICE, "https://e.com/c", EXPIRES, false, CREATED, "old");

        Link moved = link.withCampaign("new");

        assertThat(moved).isNotSameAs(link);
        assertThat(moved.code()).isEqualTo("lnk0010");
        assertThat(moved.owner()).isEqualTo(ALICE);
        assertThat(moved.url()).isEqualTo("https://e.com/c");
        assertThat(moved.expiresAt()).isEqualTo(EXPIRES);
        assertThat(moved.disabled()).isFalse();
        assertThat(moved.createdAt()).isEqualTo(CREATED);
        assertThat(moved.campaign()).isEqualTo("new");
        assertThat(link.campaign()).isEqualTo("old");
    }

    @Test
    void requiredPartsAreChecked() {
        assertThatNullPointerException()
                .isThrownBy(() -> new Link(null, ALICE, "https://e.com", null, false, CREATED))
                .withMessage("code");
        assertThatNullPointerException()
                .isThrownBy(() -> new Link("lnk0004", null, "https://e.com", null, false, CREATED))
                .withMessage("owner");
        assertThatNullPointerException()
                .isThrownBy(() -> new Link("lnk0005", ALICE, null, null, false, CREATED))
                .withMessage("url");
        assertThatNullPointerException()
                .isThrownBy(() -> new Link("lnk0006", ALICE, "https://e.com", null, false, null))
                .withMessage("createdAt");
    }
}
