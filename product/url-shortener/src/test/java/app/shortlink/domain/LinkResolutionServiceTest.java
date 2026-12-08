package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class LinkResolutionServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final OwnerId OWNER = new OwnerId("alice");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final RecordingRedirectLookup lookup = new RecordingRedirectLookup();
    private final LinkResolutionService service = new LinkResolutionService(lookup, clock);

    @Test
    void constructorRefusesNulls() {
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkResolutionService(null, clock))
                .withMessage("redirectLookup");
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkResolutionService(lookup, null))
                .withMessage("clock");
    }

    @Test
    void nullCodeIsRefused() {
        assertThatNullPointerException().isThrownBy(() -> service.resolve(null)).withMessage("code");
    }

    @Test
    void unknownCodeIsNotFound() {
        assertThatThrownBy(() -> service.resolve("nope123")).isInstanceOf(LinkNotFoundException.class);
        assertThat(lookup.found).containsExactly("nope123");
    }

    @Test
    void disabledLinkIsGoneWithReasonDisabled() {
        lookup.put(link("off1234", NOW.plusSeconds(60), true));

        assertGone("off1234", LinkGoneException.Reason.DISABLED, "This link has been disabled");
    }

    @Test
    void disabledWithoutExpiryIsGoneWithReasonDisabled() {
        lookup.put(link("off5678", null, true));

        assertGone("off5678", LinkGoneException.Reason.DISABLED, "This link has been disabled");
    }

    @Test
    void disabledAndExpiredIsGoneWithReasonDisabled() {
        lookup.put(link("both123", NOW.minusSeconds(60), true));

        assertGone("both123", LinkGoneException.Reason.DISABLED, "This link has been disabled");
    }

    @Test
    void expiresAtEqualToNowIsExpired() {
        lookup.put(link("edge123", NOW, false));

        assertGone("edge123", LinkGoneException.Reason.EXPIRED, "This link has expired");
    }

    @Test
    void expiresAtInThePastIsExpired() {
        lookup.put(link("past123", NOW.minusNanos(1000), false));

        assertGone("past123", LinkGoneException.Reason.EXPIRED, "This link has expired");
    }

    @Test
    void expiresAtOneMicrosecondInTheFutureResolves() {
        lookup.put(link("live123", NOW.plusNanos(1000), false));

        assertThat(service.resolve("live123")).isEqualTo("https://example.com/live123");
    }

    @Test
    void expiresAtOneNanosecondBeforeNowIsExpired() {
        lookup.put(link("nano001", NOW.minusNanos(1), false));

        assertGone("nano001", LinkGoneException.Reason.EXPIRED, "This link has expired");
    }

    @Test
    void expiresAtOneNanosecondAfterNowResolves() {
        lookup.put(link("nano002", NOW.plusNanos(1), false));

        assertThat(service.resolve("nano002")).isEqualTo("https://example.com/nano002");
        assertThat(lookup.found).containsExactly("nano002");
    }

    @Test
    void expiryIsJudgedAgainstTheInjectedClockOnEveryCall() {
        Link link = link("clock01", NOW, false);
        lookup.put(link);
        LinkResolutionService before =
                new LinkResolutionService(lookup, Clock.fixed(NOW.minusNanos(1), ZoneOffset.UTC));
        LinkResolutionService after = new LinkResolutionService(lookup, Clock.fixed(NOW.plusNanos(1), ZoneOffset.UTC));

        assertThat(before.resolve("clock01")).isEqualTo("https://example.com/clock01");
        assertThatThrownBy(() -> after.resolve("clock01"))
                .isInstanceOfSatisfying(
                        LinkGoneException.class,
                        e -> assertThat(e.reason()).isEqualTo(LinkGoneException.Reason.EXPIRED));
    }

    @Test
    void unknownCodeMessage() {
        assertThatThrownBy(() -> service.resolve("nope456"))
                .isInstanceOf(LinkNotFoundException.class)
                .hasMessage("No link with this code");
    }

    @Test
    void goneExceptionRefusesANullReason() {
        assertThatNullPointerException()
                .isThrownBy(() -> new LinkGoneException(null))
                .withMessage("reason");
    }

    @Test
    void noExpiryResolves() {
        lookup.put(link("forever", null, false));

        assertThat(service.resolve("forever")).isEqualTo("https://example.com/forever");
    }

    private void assertGone(String code, LinkGoneException.Reason reason, String message) {
        assertThatThrownBy(() -> service.resolve(code))
                .isInstanceOfSatisfying(
                        LinkGoneException.class, e -> assertThat(e.reason()).isEqualTo(reason))
                .hasMessage(message);
    }

    private static Link link(String code, Instant expiresAt, boolean disabled) {
        return new Link(code, OWNER, "https://example.com/" + code, expiresAt, disabled, NOW.minusSeconds(3600));
    }
}
