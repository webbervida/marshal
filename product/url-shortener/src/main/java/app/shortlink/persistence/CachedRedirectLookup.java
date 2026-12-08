package app.shortlink.persistence;

import app.shortlink.domain.Link;
import app.shortlink.domain.LinkStore;
import app.shortlink.domain.RedirectLookup;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * {@link RedirectLookup} backed by a per-instance Caffeine cache in front of the {@link LinkStore} (ADR 0001).
 * Entries live for {@code ttl} after being written (time read from the injected Clock), so cached codes keep
 * redirecting while the database is down. Misses are not cached; store failures on a miss propagate.
 */
public final class CachedRedirectLookup implements RedirectLookup {

    /** Each store read gets its own virtual thread; it parks without holding any monitor. */
    private static final Executor LOADER =
            runnable -> Thread.ofVirtual().name("redirect-lookup-load").start(runnable);

    private final LinkStore store;
    private final Ticker ticker;
    private final long ttlNanos;
    private final AsyncCache<String, Loaded> cache;

    /** A loaded link stamped (on the loader thread, before the caller sees it) with the ticker time of the load. */
    private record Loaded(Link link, long loadedAtNanos) {}

    public CachedRedirectLookup(LinkStore store, Duration ttl, long maxSize, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        Objects.requireNonNull(ttl, "ttl");
        Objects.requireNonNull(clock, "clock");
        if (ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        if (maxSize < 0) {
            throw new IllegalArgumentException("maxSize must not be negative");
        }
        this.ticker = clockTicker(clock);
        this.ttlNanos = saturatedNanos(ttl);
        this.cache = Caffeine.newBuilder()
                .expireAfter(new FromLoadTime(ttlNanos))
                .maximumSize(maxSize)
                .ticker(ticker)
                .buildAsync();
    }

    /**
     * Expire {@code ttl} after the load stamp, not after Caffeine registers the completed future: that
     * registration runs in a completion callback that may lag behind the caller, which must not extend the TTL.
     */
    private record FromLoadTime(long ttlNanos) implements Expiry<String, Loaded> {
        @Override
        public long expireAfterCreate(String key, Loaded value, long currentTime) {
            return remaining(value, currentTime);
        }

        @Override
        public long expireAfterUpdate(String key, Loaded value, long currentTime, long currentDuration) {
            return remaining(value, currentTime);
        }

        @Override
        public long expireAfterRead(String key, Loaded value, long currentTime, long currentDuration) {
            return currentDuration;
        }

        private long remaining(Loaded value, long currentTime) {
            long age = Math.max(0L, currentTime - value.loadedAtNanos());
            return Math.max(0L, ttlNanos - age);
        }
    }

    private static long saturatedNanos(Duration d) {
        try {
            return d.toNanos();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }

    @Override
    public Optional<Link> find(String code) {
        Objects.requireNonNull(code, "code");
        // The mapping function only starts the load; it never blocks inside the map's compute (which holds a
        // monitor and would pin a virtual thread's carrier). The store read runs on its own virtual thread and
        // the caller waits on the future outside any lock. Concurrent finds for one code share the in-flight
        // load. A null or failed result is removed by Caffeine, so misses are not cached and failures propagate.
        Pending pending = lookup(code);
        if (!pending.startedHere() && finishedWithoutLink(pending.future())) {
            // A miss or failure from an earlier call is still mapped until Caffeine's completion callback
            // removes it; it must not answer this call, since misses and failures are never cached.
            cache.asMap().remove(code, pending.future());
            pending = lookup(code);
        }
        Loaded loaded = await(pending.future());
        if (loaded != null && !fresh(loaded)) {
            // Caffeine may not have registered the completed load's expiry yet, so it can hand out a load older
            // than the TTL. Drop exactly that future (never a newer one) and load once more.
            cache.asMap().remove(code, pending.future());
            loaded = await(lookup(code).future());
        }
        return loaded == null ? Optional.empty() : Optional.of(loaded.link());
    }

    /** The mapped future and whether this call started it (as opposed to joining an earlier call's load). */
    private record Pending(CompletableFuture<Loaded> future, boolean startedHere) {}

    private Pending lookup(String code) {
        boolean[] started = {false};
        CompletableFuture<Loaded> future = cache.get(code, (c, ignored) -> {
            started[0] = true;
            return CompletableFuture.supplyAsync(() -> load(c), LOADER);
        });
        return new Pending(future, started[0]);
    }

    private static Loaded await(CompletableFuture<Loaded> pending) {
        try {
            return pending.join();
        } catch (CompletionException | CancellationException e) {
            throw unwrap(e);
        }
    }

    private static boolean finishedWithoutLink(CompletableFuture<Loaded> future) {
        return future.isDone() && (future.isCompletedExceptionally() || future.getNow(null) == null);
    }

    private boolean fresh(Loaded loaded) {
        return ticker.read() - loaded.loadedAtNanos() < ttlNanos;
    }

    /**
     * Removes the entry, including an in-flight load: Caffeine only stores a completed load if its future is still
     * mapped, so a load that started before the eviction cannot reinsert a stale link afterwards.
     */
    @Override
    public void evict(String code) {
        cache.synchronous().invalidate(Objects.requireNonNull(code, "code"));
    }

    private Loaded load(String code) {
        Link link = store.findByCode(code).orElse(null);
        return link == null ? null : new Loaded(link, ticker.read());
    }

    private static RuntimeException unwrap(RuntimeException e) {
        Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
        if (cause instanceof RuntimeException runtime) {
            return runtime;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return new IllegalStateException("redirect lookup failed", cause);
    }

    private static Ticker clockTicker(Clock clock) {
        return () -> {
            Instant now = clock.instant();
            return now.getEpochSecond() * 1_000_000_000L + now.getNano();
        };
    }
}
