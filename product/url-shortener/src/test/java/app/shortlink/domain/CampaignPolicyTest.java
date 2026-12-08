package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CampaignPolicyTest {

    private static final String FORMAT = "campaign must be 1-64 characters of [A-Za-z0-9_-]";
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private final CampaignPolicy on = new CampaignPolicy(true);
    private final CampaignPolicy off = CampaignPolicy.disabled();

    @Test
    void disabledIsOff() {
        assertThat(off.enabled()).isFalse();
        assertThat(on.enabled()).isTrue();
    }

    @Test
    void enabledFollowsTheConstructorFlag() {
        assertThat(new CampaignPolicy(true).enabled()).isTrue();
        assertThat(new CampaignPolicy(false).enabled()).isFalse();
        assertThat(CampaignPolicy.disabled()).isSameAs(CampaignPolicy.disabled());
    }

    @Test
    void messagesAreExact() {
        assertThat(CampaignPolicy.FORMAT_MESSAGE).isEqualTo(FORMAT);
        assertThat(CampaignPolicy.DISABLED_MESSAGE).isEqualTo("campaign is not enabled");
        assertThat(CampaignPolicy.MAX_LENGTH).isEqualTo(64);
    }

    @Test
    void visibleWithAConstructedFlagOffPolicyHidesTheCampaign() {
        CampaignPolicy constructedOff = new CampaignPolicy(false);
        Link tagged = new Link("abc1236", new OwnerId("alice"), "https://e.com/v", null, true, NOW, "Autumn");

        Link shown = constructedOff.visible(tagged);

        assertThat(shown.campaign()).isNull();
        assertThat(shown).isEqualTo(new Link("abc1236", new OwnerId("alice"), "https://e.com/v", null, true, NOW));
        assertThat(new CampaignPolicy(true).visible(tagged).campaign()).isEqualTo("Autumn");
    }

    @Test
    void forCreateWithTheFlagOnReturnsTheCampaignItself() {
        String raw = "Black-Friday_2026";
        assertThat(on.forCreate(raw)).isSameAs(raw);
        assertThat(on.requireValid(raw)).isSameAs(raw);
    }

    @Test
    void nullIsNoCampaignWithFlagOnAndOff() {
        assertThat(on.forCreate(null)).isNull();
        assertThat(off.forCreate(null)).isNull();
    }

    @Test
    void oneAndSixtyFourCharactersAreAccepted() {
        assertThat(on.forCreate("a")).isEqualTo("a");
        String sixtyFour = "Ab0_-".repeat(12) + "wxyz";
        assertThat(sixtyFour).hasSize(64);
        assertThat(on.forCreate(sixtyFour)).isEqualTo(sixtyFour);
        assertThat(on.forCreate("spring_sale-2027")).isEqualTo("spring_sale-2027");
    }

    @Test
    void caseIsPreserved() {
        assertThat(on.forCreate("Spring")).isEqualTo("Spring");
        assertThat(on.forCreate("spring")).isEqualTo("spring");
    }

    @Test
    void sixtyFiveCharactersAreRefused() {
        assertInvalid("a".repeat(65));
    }

    @Test
    void emptyAndDisallowedCharactersAreRefused() {
        for (String bad : List.of("", " ", "a b", "a.b", "é", "a/b", "a+b", "ａ", "١", "a\n", "\na", "a\u0000")) {
            assertInvalid(bad);
        }
    }

    @Test
    void flagOffRefusesAnyCampaignEvenAValidOne() {
        for (String raw : List.of("x", "spring_sale-2027", "", "a.b")) {
            assertThatThrownBy(() -> off.forCreate(raw))
                    .isInstanceOf(InvalidInputException.class)
                    .hasMessage("campaign is not enabled");
        }
    }

    @Test
    void requireValidChecksFormatRegardlessOfFlagAndRefusesNull() {
        assertThat(on.requireValid("X")).isEqualTo("X");
        assertThat(off.requireValid("X")).isEqualTo("X");
        assertThatThrownBy(() -> on.requireValid(null))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage(FORMAT);
        assertThatThrownBy(() -> on.requireValid("a.b"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage(FORMAT);
    }

    @Test
    void visibleHidesTheCampaignOnlyWhenTheFlagIsOff() {
        Link tagged = new Link("abc1234", new OwnerId("alice"), "https://e.com", null, false, NOW, "Spring");
        Link untagged = new Link("abc1235", new OwnerId("alice"), "https://e.com", null, false, NOW);

        assertThat(on.visible(tagged)).isSameAs(tagged);
        assertThat(on.visible(untagged)).isSameAs(untagged);
        assertThat(off.visible(untagged)).isSameAs(untagged);
        assertThat(off.visible(tagged)).isEqualTo(tagged.withCampaign(null));
        assertThat(off.visible(tagged).campaign()).isNull();
        assertThatNullPointerException().isThrownBy(() -> on.visible(null)).withMessage("link");
    }

    private void assertInvalid(String raw) {
        assertThatThrownBy(() -> on.forCreate(raw))
                .as("campaign %s", raw)
                .isInstanceOf(InvalidInputException.class)
                .hasMessage(FORMAT);
    }
}
