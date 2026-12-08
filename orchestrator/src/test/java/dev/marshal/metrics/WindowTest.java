package dev.marshal.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class WindowTest {

    static Window w(long from, long to) {
        return new Window(Instant.EPOCH.plusSeconds(from), Instant.EPOCH.plusSeconds(to));
    }

    @Test
    void unionMergesOverlappingAndTouchingWindows() {
        assertThat(Window.union(List.of(w(5, 8), w(0, 2), w(1, 3), w(3, 4)))).containsExactly(w(0, 4), w(5, 8));
        assertThat(Window.covered(List.of(w(0, 10), w(2, 3)))).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void coverageWithinClipsToTheGivenWindow() {
        assertThat(Window.coveredWithin(List.of(w(0, 10), w(20, 30)), w(5, 25))).isEqualTo(Duration.ofSeconds(10));
        assertThat(Window.coveredWithin(List.of(w(0, 5)), w(5, 9))).isEqualTo(Duration.ZERO);
    }

    @Test
    void aWindowCannotEndBeforeItStarts() {
        assertThatThrownBy(() -> w(2, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void concurrencyTreatsTouchingWindowsAsSequential() {
        assertThat(Concurrency.of(List.of(w(0, 5), w(5, 10)))).isEqualTo(new Concurrency(1, List.of()));
        Concurrency three = Concurrency.of(List.of(w(0, 10), w(2, 6), w(4, 8)));
        assertThat(three.max()).isEqualTo(3);
        assertThat(three.overlaps()).containsExactly(w(2, 8));
        assertThat(three.parallel()).isEqualTo(Duration.ofSeconds(6));
        assertThat(Concurrency.of(List.of())).isEqualTo(new Concurrency(0, List.of()));
    }

    @Test
    void percentilesUseNearestRank() {
        List<Double> s = List.of(10.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0);
        assertThat(Percentiles.of(s, 50)).isEqualTo(5.0);
        assertThat(Percentiles.of(s, 95)).isEqualTo(10.0);
        assertThat(Percentiles.of(List.of(), 50)).isNull();
        assertThat(Percentiles.of(List.of(7.0), 95)).isEqualTo(7.0);
    }
}
