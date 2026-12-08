package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class LinkAdminServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final OwnerId ALICE = new OwnerId("alice");
    private static final OwnerId BOB = new OwnerId("bob");

    private final InMemoryLinkStore store = new InMemoryLinkStore();
    private final RecordingRedirectLookup lookup = new RecordingRedirectLookup();
    private final LinkAdminService admin = new LinkAdminService(store, lookup);

    @Test
    void constructorRefusesNulls() {
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkAdminService(null, lookup))
                .withMessage("store");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkAdminService(store, null))
                .withMessage("redirectLookup");
    }

    @Test
    void listReturnsOnlyTheOwnersLinks() {
        Link a1 = put("a111111", ALICE, false);
        Link a2 = put("a222222", ALICE, false);
        put("b111111", BOB, false);

        assertThat(admin.list(ALICE)).containsExactly(a1, a2);
        assertThat(admin.list(new OwnerId("carol"))).isEmpty();
    }

    @Test
    void listRefusesNullOwner() {
        assertThatNullPointerException().isThrownBy(() -> admin.list(null)).withMessage("owner");
        assertThat(store.ownerLookups).isZero();
    }

    @Test
    void getReturnsTheOwnersLink() {
        Link link = put("a111111", ALICE, false);

        assertThat(admin.get(ALICE, "a111111")).isSameAs(link);
    }

    @Test
    void getRefusesNullOwner() {
        put("a111111", ALICE, false);

        assertThatNullPointerException()
                .isThrownBy(() -> admin.get(null, "a111111"))
                .withMessage("owner");
        assertThat(store.codeLookups).isZero();
    }

    @Test
    void getUnknownIsNotFound() {
        assertThatThrownBy(() -> admin.get(ALICE, "nope123")).isInstanceOf(LinkNotFoundException.class);
    }

    @Test
    void getOtherOwnersLinkIsForbidden() {
        put("a111111", ALICE, false);

        assertThatThrownBy(() -> admin.get(BOB, "a111111")).isInstanceOf(NotOwnerException.class);
    }

    @Test
    void disableDisablesInTheStoreAndEvicts() {
        put("a111111", ALICE, false);

        admin.disable(ALICE, "a111111");

        assertThat(store.disabledCodes).containsExactly("a111111");
        assertThat(store.links.get("a111111").disabled()).isTrue();
        assertThat(lookup.evicted).containsExactly("a111111");
    }

    @Test
    void disableOfAnAlreadyDisabledLinkOnlyEvicts() {
        put("a111111", ALICE, true);

        admin.disable(ALICE, "a111111");

        assertThat(store.disabledCodes).isEmpty();
        assertThat(lookup.evicted).containsExactly("a111111");
    }

    @Test
    void disableUnknownIsNotFoundAndChangesNothing() {
        assertThatThrownBy(() -> admin.disable(ALICE, "nope123")).isInstanceOf(LinkNotFoundException.class);
        assertThat(store.disabledCodes).isEmpty();
        assertThat(lookup.evicted).isEmpty();
    }

    @Test
    void disableOfOtherOwnersLinkIsForbiddenAndChangesNothing() {
        put("a111111", ALICE, false);

        assertThatThrownBy(() -> admin.disable(BOB, "a111111")).isInstanceOf(NotOwnerException.class);
        assertThat(store.disabledCodes).isEmpty();
        assertThat(store.links.get("a111111").disabled()).isFalse();
        assertThat(lookup.evicted).isEmpty();
    }

    @Test
    void disableRefusesNullOwnerBeforeAnyLookup() {
        put("a333333", ALICE, false);

        assertThatNullPointerException()
                .isThrownBy(() -> admin.disable(null, "a333333"))
                .withMessage("owner");
        assertThat(store.codeLookups).isZero();
        assertThat(store.disabledCodes).isEmpty();
        assertThat(lookup.evicted).isEmpty();
    }

    @Test
    void notFoundAndNotOwnerCarryTheirMessages() {
        put("a444444", ALICE, false);

        assertThatThrownBy(() -> admin.get(ALICE, "nope456"))
                .isInstanceOf(LinkNotFoundException.class)
                .hasMessage("No link with this code");
        assertThatThrownBy(() -> admin.get(BOB, "a444444"))
                .isInstanceOf(NotOwnerException.class)
                .hasMessage("The link belongs to another owner");
    }

    @Test
    void getReturnsTheStoredFieldsAndLooksUpOnce() {
        Link link = new Link("a555555", ALICE, "https://example.com/g", NOW.plusSeconds(60), true, NOW);
        store.put(link);

        Link read = admin.get(ALICE, "a555555");

        assertThat(read).isEqualTo(link);
        assertThat(read.disabled()).isTrue();
        assertThat(read.expiresAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(store.codeLookups).isEqualTo(1);
    }

    @Test
    void listReturnsTheOwnersLinksInStoreOrderAndLooksUpOnce() {
        Link b = put("b999999", ALICE, true);
        Link a = put("a999999", ALICE, false);

        assertThat(admin.list(ALICE)).containsExactly(b, a);
        assertThat(store.ownerLookups).isEqualTo(1);
    }

    @Test
    void disableTwiceStoresOnceAndEvictsTwice() {
        put("a666666", ALICE, false);

        admin.disable(ALICE, "a666666");
        admin.disable(ALICE, "a666666");

        assertThat(store.disabledCodes).containsExactly("a666666");
        assertThat(lookup.evicted).containsExactly("a666666", "a666666");
    }

    private Link put(String code, OwnerId owner, boolean disabled) {
        Link link = new Link(code, owner, "https://example.com/" + code, null, disabled, NOW);
        store.put(link);
        return link;
    }
}
