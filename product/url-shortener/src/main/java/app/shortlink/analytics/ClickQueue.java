package app.shortlink.analytics;

import app.shortlink.domain.ClickEvent;
import app.shortlink.domain.ClickSink;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Collection;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Bounded in-memory click queue (ADR 0003, at-most-once). {@link #offer} never blocks: a full queue drops the click
 * and increments {@code shortlink.clicks.dropped}. The counter carries no tags with user data.
 */
public final class ClickQueue implements ClickSink {

    public static final String DROPPED_METRIC = "shortlink.clicks.dropped";

    private final BlockingQueue<ClickEvent> queue;
    private final Counter dropped;

    public ClickQueue(int capacity, MeterRegistry registry) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.dropped = Counter.builder(DROPPED_METRIC)
                .description("Clicks dropped instead of being queued or stored")
                .register(Objects.requireNonNull(registry, "registry"));
    }

    @Override
    public boolean offer(ClickEvent event) {
        boolean queued = queue.offer(event);
        if (!queued) {
            dropped.increment();
        }
        return queued;
    }

    @Override
    public void dropped(long count) {
        if (count > 0) {
            dropped.increment(count);
        }
    }

    /** Waits up to {@code timeout} for the next click; null if none arrived. */
    ClickEvent poll(Duration timeout) throws InterruptedException {
        return queue.poll(timeout.toNanos(), TimeUnit.NANOSECONDS);
    }

    /** Moves up to {@code max} queued clicks into {@code target} without waiting. */
    int drainTo(Collection<? super ClickEvent> target, int max) {
        return queue.drainTo(target, max);
    }

    public int size() {
        return queue.size();
    }

    /** Total clicks dropped so far. */
    public double droppedCount() {
        return dropped.count();
    }
}
