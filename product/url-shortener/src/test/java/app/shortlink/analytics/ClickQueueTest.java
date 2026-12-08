package app.shortlink.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.shortlink.domain.ClickEvent;
import app.shortlink.domain.UserAgentClass;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class ClickQueueTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ClickQueue queue = new ClickQueue(3, registry);

    static ClickEvent click(int i) {
        return new ClickEvent(
                "code" + i, Instant.parse("2026-06-01T12:00:00Z"), null, UserAgentClass.OTHER, "a".repeat(64));
    }

    @Test
    void registersTheDroppedCounterAtZero() {
        assertThat(registry.get(ClickQueue.DROPPED_METRIC).counter().count()).isZero();
        assertThat(registry.get(ClickQueue.DROPPED_METRIC).counter().getId().getTags())
                .isEmpty();
    }

    @Test
    @Timeout(2)
    void fullQueueDoesNotBlockAndCountsEveryDroppedClick() {
        for (int i = 0; i < 3; i++) {
            assertThat(queue.offer(click(i))).isTrue();
        }

        for (int i = 3; i < 8; i++) {
            assertThat(queue.offer(click(i))).isFalse();
        }

        assertThat(queue.size()).isEqualTo(3);
        assertThat(registry.get(ClickQueue.DROPPED_METRIC).counter().count()).isEqualTo(5.0);
        assertThat(queue.droppedCount()).isEqualTo(5.0);
    }

    @Test
    void droppedAddsTheGivenCount() {
        queue.dropped(4);
        queue.dropped(0);
        queue.dropped(-1);

        assertThat(registry.get(ClickQueue.DROPPED_METRIC).counter().count()).isEqualTo(4.0);
    }

    @Test
    void pollAndDrainKeepFifoOrder() throws InterruptedException {
        queue.offer(click(1));
        queue.offer(click(2));
        queue.offer(click(3));

        List<ClickEvent> batch = new ArrayList<>();
        batch.add(queue.poll(Duration.ofMillis(10)));
        assertThat(queue.drainTo(batch, 10)).isEqualTo(2);

        assertThat(batch).extracting(ClickEvent::code).containsExactly("code1", "code2", "code3");
        assertThat(queue.poll(Duration.ofMillis(10))).isNull();
    }

    @Test
    void capacityMustBePositive() {
        assertThatThrownBy(() -> new ClickQueue(0, registry)).isInstanceOf(IllegalArgumentException.class);
    }
}
