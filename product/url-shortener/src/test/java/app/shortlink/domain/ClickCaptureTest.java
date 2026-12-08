package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ClickCaptureTest {

    /** 23:30 UTC on June 1st: the salt must come from the UTC day, not a local one. */
    private static final Instant NOW = Instant.parse("2026-06-01T23:30:00Z");

    private static final LocalDate DAY = LocalDate.of(2026, 6, 1);
    private static final String SALT = "0123456789abcdef".repeat(4);
    private static final String BROWSER = "Mozilla/5.0 (X11; Linux x86_64; rv:121.0) Gecko/20100101 Firefox/121.0";

    private final MapSalts salts = new MapSalts();
    private final RecordingSink sink = new RecordingSink();
    private final ClickCapture capture = new ClickCapture(Clock.fixed(NOW, ZoneOffset.ofHours(2)), salts, sink);

    @Test
    void capturesAPrivacyReducedClick() {
        salts.put(DAY, SALT);

        capture.capture("abc1234", "203.0.113.5", "https://News.Example.com/a?token=secret", BROWSER);

        assertThat(sink.events).singleElement().satisfies(e -> {
            assertThat(e.code()).isEqualTo("abc1234");
            assertThat(e.clickedAt()).isEqualTo(NOW);
            assertThat(e.referrerHost()).isEqualTo("news.example.com");
            assertThat(e.userAgentClass()).isEqualTo(UserAgentClass.BROWSER);
            assertThat(e.visitorHash()).isEqualTo(Sha256.hex("203.0.113.5" + SALT));
            assertThat(e.toString()).doesNotContain("203.0.113.5", "secret", "token");
        });
        assertThat(sink.dropped).isZero();
    }

    @Test
    void missingHeadersGiveNullReferrerAndOther() {
        salts.put(DAY, SALT);

        capture.capture("abc1234", "203.0.113.5", null, null);

        assertThat(sink.events).singleElement().satisfies(e -> {
            assertThat(e.referrerHost()).isNull();
            assertThat(e.userAgentClass()).isEqualTo(UserAgentClass.OTHER);
        });
    }

    @Test
    void missingSaltDropsAndCountsTheClick() {
        salts.put(DAY.plusDays(1), SALT);

        capture.capture("abc1234", "203.0.113.5", null, BROWSER);

        assertThat(sink.events).isEmpty();
        assertThat(sink.dropped).isEqualTo(1);
    }

    @Test
    void failuresAreSwallowedAndCounted() {
        ClickCapture broken = new ClickCapture(
                Clock.fixed(NOW, ZoneOffset.UTC),
                day -> {
                    throw new IllegalStateException("salt store broken");
                },
                sink);

        broken.capture("abc1234", "203.0.113.5", null, null);

        assertThat(sink.dropped).isEqualTo(1);
    }

    @Test
    void failingSinkNeverThrows() {
        salts.put(DAY, SALT);
        ClickSink failing = new ClickSink() {
            @Override
            public boolean offer(ClickEvent event) {
                throw new IllegalStateException("offer failed");
            }

            @Override
            public void dropped(long count) {
                throw new IllegalStateException("counter failed");
            }
        };
        ClickCapture capture = new ClickCapture(Clock.fixed(NOW, ZoneOffset.UTC), salts, failing);

        capture.capture("abc1234", "203.0.113.5", null, null);
        // reaching this line is the assertion
    }

    @Test
    void sameIpSameDayGivesSameVisitorDifferentDayDiffers() {
        salts.put(DAY, SALT);
        salts.put(DAY.plusDays(1), "f".repeat(64));
        ClickCapture nextDay = new ClickCapture(Clock.fixed(NOW.plusSeconds(3600), ZoneOffset.UTC), salts, sink);

        capture.capture("abc1234", "203.0.113.5", null, null);
        capture.capture("abc1234", "203.0.113.5", null, null);
        nextDay.capture("abc1234", "203.0.113.5", null, null);

        assertThat(sink.events.get(0).visitorHash())
                .isEqualTo(sink.events.get(1).visitorHash());
        assertThat(sink.events.get(2).visitorHash())
                .isNotEqualTo(sink.events.get(0).visitorHash());
    }

    @Test
    void missingClientIpIsHashedAsEmpty() {
        salts.put(DAY, SALT);

        capture.capture("abc1234", null, null, null);

        assertThat(sink.events)
                .singleElement()
                .satisfies(e -> assertThat(e.visitorHash()).isEqualTo(Sha256.hex(SALT)));
        assertThat(sink.dropped).isZero();
    }

    @Test
    void constructorRefusesNulls() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        assertThatNullPointerException()
                .isThrownBy(() -> new ClickCapture(null, salts, sink))
                .withMessage("clock");
        assertThatNullPointerException()
                .isThrownBy(() -> new ClickCapture(clock, null, sink))
                .withMessage("salts");
        assertThatNullPointerException()
                .isThrownBy(() -> new ClickCapture(clock, salts, null))
                .withMessage("sink");
    }

    @Test
    void clickEventRefusesNullRequiredParts() {
        assertThatNullPointerException()
                .isThrownBy(() -> new ClickEvent(null, NOW, null, UserAgentClass.BOT, "h"))
                .withMessage("code");
        assertThatNullPointerException()
                .isThrownBy(() -> new ClickEvent("abc1234", null, null, UserAgentClass.BOT, "h"))
                .withMessage("clickedAt");
        assertThatNullPointerException()
                .isThrownBy(() -> new ClickEvent("abc1234", NOW, null, null, "h"))
                .withMessage("userAgentClass");
        assertThatNullPointerException()
                .isThrownBy(() -> new ClickEvent("abc1234", NOW, null, UserAgentClass.BOT, null))
                .withMessage("visitorHash");
    }

    private static final class MapSalts implements DailySaltSource {
        final Map<LocalDate, String> salts = new HashMap<>();

        void put(LocalDate day, String salt) {
            salts.put(day, salt);
        }

        @Override
        public Optional<String> saltFor(LocalDate utcDay) {
            return Optional.ofNullable(salts.get(utcDay));
        }
    }

    private static final class RecordingSink implements ClickSink {
        final List<ClickEvent> events = new ArrayList<>();
        long dropped;

        @Override
        public boolean offer(ClickEvent event) {
            events.add(event);
            return true;
        }

        @Override
        public void dropped(long count) {
            dropped += count;
        }
    }
}
