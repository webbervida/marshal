package dev.marshal.store;

import dev.marshal.util.Hashing;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * A thread-safe {@link EventLog} held in memory, for unit tests and the simulator.
 *
 * <p>Each run has its own lock ({@link ReentrantLock}, which does not pin virtual threads), held
 * for the whole of an append, so a run's chain cannot fork. Payloads and blobs are copied on the
 * way in and out, so callers cannot mutate what has been recorded.
 */
public final class InMemoryEventLog implements EventLog {

    private final Clock clock;
    private final ConcurrentMap<String, Chain> chains = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, byte[]> blobs = new ConcurrentHashMap<>();

    public InMemoryEventLog() {
        this(Clock.systemUTC());
    }

    /** @param clock source of event timestamps; truncated to microseconds */
    public InMemoryEventLog(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Event append(NewEvent event) {
        Objects.requireNonNull(event, "event");
        Chain chain = chains.computeIfAbsent(event.runId(), id -> new Chain());
        return chain.locked(() -> {
            Instant at = clock.instant().truncatedTo(ChronoUnit.MICROS);
            StoredEvent stored = StoredEvent.seal(event, chain.head.seq() + 1, at, chain.head.hash());
            chain.events.add(stored);
            chain.head = RunHead.of(stored.event());
            return stored.event();
        });
    }

    @Override
    public List<Event> read(String runId) {
        return readAfter(runId, 0);
    }

    @Override
    public List<Event> readAfter(String runId, long afterSeq) {
        if (afterSeq < 0) {
            throw new IllegalArgumentException("afterSeq must be >= 0: " + afterSeq);
        }
        Chain chain = chains.get(runId);
        if (chain == null) {
            return List.of();
        }
        return chain.locked(() -> chain.events.stream()
                .map(StoredEvent::event)
                .filter(e -> e.seq() > afterSeq)
                .toList());
    }

    @Override
    public List<String> runs() {
        return chains.entrySet().stream()
                .filter(entry ->
                        entry.getValue().locked(() -> !entry.getValue().events.isEmpty()))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    @Override
    public Optional<Event> head(String runId) {
        Chain chain = chains.get(runId);
        if (chain == null) {
            return Optional.empty();
        }
        return chain.locked(() -> chain.events.isEmpty()
                ? Optional.<Event>empty()
                : Optional.of(chain.events.getLast().event()));
    }

    @Override
    public VerifyReport verify(String runId) {
        Chain chain = chains.get(runId);
        if (chain == null) {
            return ChainVerifier.verify(runId, List.of(), null);
        }
        return chain.locked(() -> ChainVerifier.verify(runId, List.copyOf(chain.events), chain.head));
    }

    @Override
    public String putBlob(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        String hash = Hashing.sha256(bytes);
        blobs.putIfAbsent(hash, bytes.clone());
        return hash;
    }

    @Override
    public Optional<byte[]> getBlob(String sha256) {
        Checks.sha256Hex(sha256, "sha256");
        byte[] bytes = blobs.get(sha256);
        if (bytes == null) {
            return Optional.empty();
        }
        if (!Hashing.sha256(bytes).equals(sha256)) {
            throw new IntegrityException("blob " + sha256 + " does not match its content hash");
        }
        return Optional.of(bytes.clone());
    }

    /** One run's events and head; every field is guarded by {@code lock}. */
    private static final class Chain {
        private final ReentrantLock lock = new ReentrantLock();
        private final List<StoredEvent> events = new ArrayList<>();
        private RunHead head = RunHead.EMPTY;

        <T> T locked(Supplier<T> action) {
            lock.lock();
            try {
                return action.get();
            } finally {
                lock.unlock();
            }
        }
    }
}
