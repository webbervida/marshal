package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RateLimitedExceptionTest {

    @Test
    void secondsToWaitRoundsUp() {
        assertEquals(1, RateLimitedException.secondsToWait(1));
        assertEquals(1, RateLimitedException.secondsToWait(999_999_999L));
        assertEquals(1, RateLimitedException.secondsToWait(1_000_000_000L));
        assertEquals(2, RateLimitedException.secondsToWait(1_000_000_001L));
        assertEquals(60, RateLimitedException.secondsToWait(59_500_000_000L));
        assertEquals(60, RateLimitedException.secondsToWait(60_000_000_000L));
    }

    @Test
    void secondsToWaitIsAtLeastOne() {
        assertEquals(1, RateLimitedException.secondsToWait(0));
        assertEquals(1, RateLimitedException.secondsToWait(-5));
    }

    @Test
    void retryAfterIsAtLeastOne() {
        assertEquals(1, new RateLimitedException(0).retryAfterSeconds());
        assertEquals(1, new RateLimitedException(-3).retryAfterSeconds());
        assertEquals(42, new RateLimitedException(42).retryAfterSeconds());
    }

    @ParameterizedTest
    @CsvSource({
        "1, 1",
        "999999999, 1",
        "1000000000, 1",
        "1000000001, 2",
        "1999999999, 2",
        "2000000000, 2",
        "2000000001, 3",
        "9223372036854775807, 9223372037"
    })
    void secondsToWaitIsTheCeilingOfWholeSeconds(long nanos, long seconds) {
        assertThat(RateLimitedException.secondsToWait(nanos)).isEqualTo(seconds);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L, -5L, -999_999_999L, -1_000_000_000L, -1_000_000_001L, Long.MIN_VALUE})
    void secondsToWaitOfZeroOrNegativeIsOne(long nanos) {
        assertThat(RateLimitedException.secondsToWait(nanos)).isEqualTo(1L);
    }

    @ParameterizedTest
    @CsvSource({
        "0, 1",
        "-5, 1",
        "-9223372036854775808, 1",
        "1, 1",
        "2, 2",
        "7, 7",
        "9223372036854775807, 9223372036854775807"
    })
    void constructorClampsRetryAfterToAtLeastOne(long requested, long expected) {
        RateLimitedException e = new RateLimitedException(requested);

        assertThat(e.retryAfterSeconds()).isEqualTo(expected);
        assertThat(e).isInstanceOf(RuntimeException.class).hasMessage("Too many link creations; retry later");
    }
}
