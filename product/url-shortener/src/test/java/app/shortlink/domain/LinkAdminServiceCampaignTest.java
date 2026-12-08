package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Campaign visibility on admin reads (URL-303 REQ-003, REQ-009). */
class LinkAdminServiceCampaignTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final OwnerId ALICE = new OwnerId("alice");

    private final InMemoryLinkStore store = new InMemoryLinkStore();
    private final RecordingRedirectLookup lookup = new RecordingRedirectLookup();

    @Test
    void constructorRefusesNullPolicy() {
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkAdminService(store, lookup, null))
                .withMessage("campaignPolicy");
    }

    @Test
    void flagOnReadsReturnTheStoredCampaignExactly() {
        LinkAdminService admin = new LinkAdminService(store, lookup, new CampaignPolicy(true));
        put("a111111", "Spring");
        put("a222222", null);

        assertThat(admin.get(ALICE, "a111111").campaign()).isEqualTo("Spring");
        assertThat(admin.get(ALICE, "a222222").campaign()).isNull();
        assertThat(admin.list(ALICE)).extracting(Link::campaign).containsExactly("Spring", null);
    }

    @Test
    void flagOffReadsHideTheCampaignOfATaggedRow() {
        LinkAdminService admin = new LinkAdminService(store, lookup, CampaignPolicy.disabled());
        Link tagged = put("a111111", "spring");

        Link read = admin.get(ALICE, "a111111");
        assertThat(read.campaign()).isNull();
        assertThat(read).isEqualTo(tagged.withCampaign(null));
        assertThat(admin.list(ALICE)).extracting(Link::campaign).containsExactly((String) null);
    }

    @Test
    void twoArgumentConstructorIsFlagOff() {
        LinkAdminService admin = new LinkAdminService(store, lookup);
        put("a111111", "spring");

        assertThat(admin.get(ALICE, "a111111").campaign()).isNull();
    }

    @Test
    void disableOfATaggedLinkStillWorksWithTheFlagOff() {
        LinkAdminService admin = new LinkAdminService(store, lookup, CampaignPolicy.disabled());
        put("a111111", "spring");

        admin.disable(ALICE, "a111111");

        assertThat(store.disabledCodes).containsExactly("a111111");
        assertThat(lookup.evicted).containsExactly("a111111");
    }

    private Link put(String code, String campaign) {
        Link link = new Link(code, ALICE, "https://example.com/" + code, null, false, NOW, campaign);
        store.put(link);
        return link;
    }
}
