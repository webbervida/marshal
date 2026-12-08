package dev.marshal.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** Behaviour every {@link EventLog} must have. Subclasses supply the implementation. */
abstract class EventLogContract {

    protected abstract EventLog newLog(Clock clock);

    protected final EventLog newLog() {
        return newLog(Clock.systemUTC());
    }

    protected static String newRunId() {
        return "run-" + UUID.randomUUID();
    }

    protected static JsonNode payload(int n) {
        ObjectNode node = Json.MAPPER.createObjectNode();
        node.put("n", n);
        node.putObject("nested").put("z", "last").put("a", "first");
        return node;
    }

    @Test
    void chainLinksEveryEventToItsPredecessor() {
        EventLog log = newLog();
        String run = newRunId();
        List<Event> appended = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            appended.add(log.append(NewEvent.of(run, "orchestrator", "tick", payload(i))));
        }

        assertThat(appended).extracting(Event::seq).containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(appended.getFirst().prevHash()).isEqualTo(Event.GENESIS_HASH);
        for (int i = 1; i < appended.size(); i++) {
            assertThat(appended.get(i).prevHash()).isEqualTo(appended.get(i - 1).hash());
        }
        for (Event e : appended) {
            assertThat(e.hash()).isEqualTo(e.computeHash());
            assertThat(e.payloadHash()).isEqualTo(Hashing.canonical(e.payload()));
        }
        assertThat(log.read(run)).containsExactlyElementsOf(appended);
        assertThat(log.verify(run)).isEqualTo(new VerifyReport.Intact(run, 5));
    }

    @Test
    void recordsEveryCallerSuppliedField() {
        EventLog log = newLog();
        String run = newRunId();
        String promptHash = Hashing.sha256("prompt");
        Event e = log.append(NewEvent.of(run, "agent:implementer", "model.call", payload(1))
                .withNode("build")
                .withAttempt(2)
                .withModel("claude-x")
                .withPromptHash(promptHash)
                .withProvenance(Provenance.REPLAY));

        assertThat(log.read(run)).containsExactly(e);
        assertThat(e)
                .extracting(
                        Event::nodeId,
                        Event::attempt,
                        Event::actor,
                        Event::type,
                        Event::modelId,
                        Event::promptHash,
                        Event::provenance)
                .containsExactly(
                        "build", 2, "agent:implementer", "model.call", "claude-x", promptHash, Provenance.REPLAY);
    }

    @Test
    void runsAreIndependentChains() {
        EventLog log = newLog();
        String a = newRunId();
        String b = newRunId();
        log.append(NewEvent.of(a, "orchestrator", "t", payload(1)));
        Event firstOfB = log.append(NewEvent.of(b, "orchestrator", "t", payload(1)));

        assertThat(firstOfB.seq()).isEqualTo(1);
        assertThat(firstOfB.prevHash()).isEqualTo(Event.GENESIS_HASH);
        assertThat(log.runs()).contains(a, b);
    }

    @Test
    void readAfterHeadAndUnknownRuns() {
        EventLog log = newLog();
        String run = newRunId();
        for (int i = 0; i < 4; i++) {
            log.append(NewEvent.of(run, "orchestrator", "t", payload(i)));
        }

        assertThat(log.readAfter(run, 2)).extracting(Event::seq).containsExactly(3L, 4L);
        assertThat(log.readAfter(run, 4)).isEmpty();
        assertThat(log.head(run)).get().extracting(Event::seq).isEqualTo(4L);

        String unknown = newRunId();
        assertThat(log.read(unknown)).isEmpty();
        assertThat(log.head(unknown)).isEmpty();
        assertThat(log.runs()).doesNotContain(unknown);
        assertThat(log.verify(unknown)).isEqualTo(new VerifyReport.Intact(unknown, 0));
    }

    @Test
    void recordedPayloadCannotBeMutatedByTheCaller() {
        EventLog log = newLog();
        String run = newRunId();
        ObjectNode mutable = (ObjectNode) payload(1);
        Event e = log.append(NewEvent.of(run, "orchestrator", "t", mutable));
        mutable.put("n", 99);
        ((ObjectNode) e.payload()).put("n", 98);

        assertThat(log.read(run).getFirst().payload().get("n").asInt()).isEqualTo(1);
        assertThat(log.verify(run).ok()).isTrue();
    }

    @Test
    void timestampsAreTruncatedToMicrosAndRoundTripExactly() {
        Instant withNanos = Instant.parse("2026-12-03T10:15:30.123456789Z");
        EventLog log = newLog(Clock.fixed(withNanos, ZoneOffset.UTC));
        String run = newRunId();
        Event e = log.append(NewEvent.of(run, "orchestrator", "t", payload(1)));

        assertThat(e.at()).isEqualTo(Instant.parse("2026-12-03T10:15:30.123456Z"));
        assertThat(log.read(run).getFirst()).isEqualTo(e);
        assertThat(log.verify(run).ok()).isTrue();
    }

    @Test
    void concurrentAppendsToOneRunProduceAGaplessUnforkedChain() throws Exception {
        EventLog log = newLog();
        String run = newRunId();
        int threads = 16;
        int perThread = 10;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<Event>>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int t = 0; t < threads; t++) {
                int thread = t;
                futures.add(pool.submit(() -> {
                    start.await();
                    List<Event> mine = new ArrayList<>();
                    for (int i = 0; i < perThread; i++) {
                        mine.add(log.append(NewEvent.of(run, "agent:" + thread, "t", payload(i))));
                    }
                    return mine;
                }));
            }
            start.countDown();
        }
        List<Long> returnedSeqs = new ArrayList<>();
        for (Future<List<Event>> f : futures) {
            f.get().forEach(e -> returnedSeqs.add(e.seq()));
        }

        long total = (long) threads * perThread;
        List<Long> expected = LongStream.rangeClosed(1, total).boxed().toList();
        assertThat(returnedSeqs).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(log.read(run)).extracting(Event::seq).containsExactlyElementsOf(expected);
        assertThat(log.verify(run)).isEqualTo(new VerifyReport.Intact(run, total));
    }

    @Test
    void blobsAreContentAddressedAndIdempotent() {
        EventLog log = newLog();
        byte[] bytes = ("blob " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);

        String hash = log.putBlob(bytes);
        assertThat(hash).isEqualTo(Hashing.sha256(bytes));
        assertThat(log.putBlob(bytes.clone())).isEqualTo(hash);
        assertThat(log.getBlob(hash)).hasValueSatisfying(b -> assertThat(b).isEqualTo(bytes));
        assertThat(log.getBlob(Hashing.sha256("never stored " + UUID.randomUUID())))
                .isEmpty();
        assertThat(log.getBlob(log.putBlob(new byte[0])))
                .hasValueSatisfying(b -> assertThat(b).isEmpty());
    }

    @Test
    void rejectsMalformedBlobHash() {
        EventLog log = newLog();
        assertThatThrownBy(() -> log.getBlob("ABC")).isInstanceOf(IllegalArgumentException.class);
    }
}
