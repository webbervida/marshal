package app.shortlink.analytics;

import static app.shortlink.analytics.ClickQueueTest.click;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.shortlink.domain.ClickEvent;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.SmartLifecycle;

class ClickBatchWriterTest {

    private static final Duration FLUSH = Duration.ofMillis(200);

    private final ClickQueue queue = new ClickQueue(100, new SimpleMeterRegistry());
    private final RecordingRepository repository = new RecordingRepository();
    private ClickBatchWriter writer;

    @AfterEach
    void stopWriter() {
        if (writer != null) {
            writer.stop();
        }
    }

    @Test
    void queuedClicksAreWrittenInBatchesOfAtMostBatchSize() throws InterruptedException {
        for (int i = 0; i < 10; i++) {
            queue.offer(click(i));
        }
        repository.expect(10);
        writer = new ClickBatchWriter(queue, repository, 4, FLUSH);

        writer.start();

        assertThat(repository.await()).isTrue();
        assertThat(repository.batches).extracting(List::size).containsExactly(4, 4, 2);
        assertThat(repository.batches.stream().flatMap(List::stream).map(ClickEvent::code))
                .containsExactly(
                        "code0", "code1", "code2", "code3", "code4", "code5", "code6", "code7", "code8", "code9");
    }

    @Test
    void severalClicksGoIntoOneWrite() throws InterruptedException {
        for (int i = 0; i < 5; i++) {
            queue.offer(click(i));
        }
        repository.expect(5);
        writer = new ClickBatchWriter(queue, repository, 500, FLUSH);

        writer.start();

        assertThat(repository.await()).isTrue();
        assertThat(repository.batches).hasSize(1);
        assertThat(repository.batches.get(0)).hasSize(5);
    }

    @Test
    void clicksArrivingWhileRunningAreWrittenWithinTheFlushInterval() throws InterruptedException {
        writer = new ClickBatchWriter(queue, repository, 500, FLUSH);
        writer.start();
        repository.expect(1);

        queue.offer(click(1));

        assertThat(repository.await()).isTrue();
    }

    @Test
    void failedWriteCountsTheWholeBatchAsDroppedAndKeepsRunning() throws InterruptedException {
        repository.failNext = true;
        for (int i = 0; i < 3; i++) {
            queue.offer(click(i));
        }
        writer = new ClickBatchWriter(queue, repository, 500, FLUSH);
        writer.start();
        repository.expect(1);

        // the first write fails; the next click is still written
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (queue.droppedCount() < 3 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        queue.offer(click(9));

        assertThat(repository.await()).isTrue();
        assertThat(queue.droppedCount()).isEqualTo(3.0);
        assertThat(repository.batches)
                .singleElement()
                .satisfies(b -> assertThat(b).extracting(ClickEvent::code).containsExactly("code9"));
    }

    @Test
    void stopWritesWhatIsStillQueued() {
        writer = new ClickBatchWriter(queue, repository, 3, FLUSH);
        writer.start();
        for (int i = 0; i < 7; i++) {
            queue.offer(click(i));
        }

        writer.stop();

        assertThat(writer.isRunning()).isFalse();
        assertThat(repository.batches.stream().mapToInt(List::size).sum()).isEqualTo(7);
        assertThat(queue.size()).isZero();
    }

    @Test
    void startAndStopAreIdempotent() {
        writer = new ClickBatchWriter(queue, repository, 3, FLUSH);
        writer.start();
        writer.start();
        assertThat(writer.isRunning()).isTrue();

        writer.stop();
        writer.stop();
        assertThat(writer.isRunning()).isFalse();
        // stops after the web server (Boot's web server lifecycles sit at DEFAULT_PHASE - 1024 / - 2048)
        assertThat(writer.getPhase()).isLessThan(SmartLifecycle.DEFAULT_PHASE - 2048);
    }

    @Test
    void invalidSettingsAreRejected() {
        assertThatThrownBy(() -> new ClickBatchWriter(queue, repository, 0, FLUSH))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClickBatchWriter(queue, repository, 1, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static final class RecordingRepository implements ClickRepository {
        final List<List<ClickEvent>> batches = new CopyOnWriteArrayList<>();
        volatile boolean failNext;
        private volatile CountDownLatch written = new CountDownLatch(0);

        void expect(int clicks) {
            written = new CountDownLatch(clicks);
        }

        boolean await() throws InterruptedException {
            return written.await(5, TimeUnit.SECONDS);
        }

        @Override
        public void insertBatch(List<ClickEvent> clicks) {
            if (failNext) {
                failNext = false;
                throw new IllegalStateException("database down");
            }
            batches.add(List.copyOf(clicks));
            for (int i = 0; i < clicks.size(); i++) {
                written.countDown();
            }
        }
    }
}
