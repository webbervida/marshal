package app.shortlink.analytics;

import app.shortlink.domain.ClickEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * One virtual thread moving clicks from the {@link ClickQueue} to the database: waits up to the flush interval for a
 * click, then drains up to the batch size and writes them in one batch. A failed write is counted as dropped and
 * logged with the count only. On stop the queue is drained once.
 *
 * <p>Runs in a low lifecycle phase so it stops after the web server, i.e. after the last redirect was captured.
 */
public final class ClickBatchWriter implements SmartLifecycle {

    /** Stops after the web server (higher phases stop first). */
    static final int PHASE = SmartLifecycle.DEFAULT_PHASE - 4096;

    private static final Logger log = LoggerFactory.getLogger(ClickBatchWriter.class);
    private static final Duration JOIN_GRACE = Duration.ofSeconds(10);

    private final ClickQueue queue;
    private final ClickRepository repository;
    private final int batchSize;
    private final Duration flushInterval;
    private final ReentrantLock lifecycle = new ReentrantLock();

    private volatile boolean running;
    private Thread worker;

    public ClickBatchWriter(ClickQueue queue, ClickRepository repository, int batchSize, Duration flushInterval) {
        this.queue = Objects.requireNonNull(queue, "queue");
        this.repository = Objects.requireNonNull(repository, "repository");
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
        Objects.requireNonNull(flushInterval, "flushInterval");
        if (flushInterval.isNegative() || flushInterval.isZero()) {
            throw new IllegalArgumentException("flushInterval must be positive");
        }
        this.batchSize = batchSize;
        this.flushInterval = flushInterval;
    }

    @Override
    public void start() {
        lifecycle.lock();
        try {
            if (running) {
                return;
            }
            running = true;
            worker = Thread.ofVirtual().name("click-batch-writer").start(this::run);
        } finally {
            lifecycle.unlock();
        }
    }

    @Override
    public void stop() {
        Thread toJoin;
        lifecycle.lock();
        try {
            if (!running) {
                return;
            }
            running = false;
            toJoin = worker;
            worker = null;
        } finally {
            lifecycle.unlock();
        }
        try {
            if (!toJoin.join(flushInterval.plus(JOIN_GRACE))) {
                log.warn("Click writer did not stop in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }

    private void run() {
        List<ClickEvent> batch = new ArrayList<>(batchSize);
        while (running) {
            try {
                ClickEvent first = queue.poll(flushInterval);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, batchSize - 1);
                write(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } finally {
                batch.clear();
            }
        }
        drainOnce(batch);
    }

    /** Writes what is queued right now (not what arrives meanwhile), in batches. */
    private void drainOnce(List<ClickEvent> batch) {
        int remaining = queue.size();
        while (remaining > 0) {
            int drained = queue.drainTo(batch, Math.min(batchSize, remaining));
            if (drained == 0) {
                break;
            }
            remaining -= drained;
            write(batch);
            batch.clear();
        }
    }

    private void write(List<ClickEvent> batch) {
        if (batch.isEmpty()) {
            return;
        }
        try {
            repository.insertBatch(List.copyOf(batch));
        } catch (RuntimeException e) {
            queue.dropped(batch.size());
            log.warn("Dropped {} clicks: batch write failed", batch.size());
        }
    }
}
