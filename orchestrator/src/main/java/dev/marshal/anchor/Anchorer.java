package dev.marshal.anchor;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.store.VerifyReport;
import dev.marshal.util.Json;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Anchors a run's current head into every configured {@link Sink}, then records the outcome of
 * each in the run's log: {@code anchor.recorded} or {@code anchor.pending} with the reason.
 *
 * <p>Invariants: a chain that does not verify is never anchored (nothing is appended, and the
 * outcome carries the broken report); a failing sink never stops the others and never throws.
 * Because outcome events are appended after anchoring, the anchored seq is always behind the new
 * head; the next anchoring covers them.
 */
public final class Anchorer {

    /** One place to anchor to, e.g. {@code git} or {@code tsa}. */
    public record Sink(String kind, Function<AnchorStatement, Anchor> make) {
        public Sink {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(make, "make");
        }
    }

    /** What happened at one sink. */
    public sealed interface Result {
        String kind();

        record Made(String kind, Anchor anchor) implements Result {}

        record Pending(String kind, String reason) implements Result {}
    }

    /** The chain as verified before anchoring, and one result per sink (none if the chain is broken). */
    public record Outcome(VerifyReport chain, AnchorStatement statement, List<Result> results) {}

    private final EventLog log;
    private final Clock clock;

    public Anchorer(EventLog log, Clock clock) {
        this.log = Objects.requireNonNull(log, "log");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Anchors the run's chain head to each sink.
     *
     * @throws IllegalArgumentException if the run has no events or its id cannot be anchored */
    public Outcome anchor(String runId, List<Sink> sinks) {
        AnchorStatement.requireAnchorableRunId(runId);
        VerifyReport chain = log.verify(runId);
        if (!chain.ok()) {
            return new Outcome(chain, null, List.of());
        }
        Event head = log.head(runId).orElseThrow(() -> new IllegalArgumentException("run " + runId + " has no events"));
        AnchorStatement statement = new AnchorStatement(runId, head.seq(), head.hash(), clock.instant());
        List<Result> results = new ArrayList<>();
        for (Sink sink : sinks) {
            results.add(attempt(sink, statement));
        }
        for (Result r : results) {
            log.append(NewEvent.of(
                    runId,
                    "orchestrator",
                    r instanceof Result.Made ? "anchor.recorded" : "anchor.pending",
                    payload(statement, r)));
        }
        return new Outcome(chain, statement, List.copyOf(results));
    }

    private static Result attempt(Sink sink, AnchorStatement statement) {
        try {
            return new Result.Made(sink.kind(), sink.make().apply(statement));
        } catch (RuntimeException e) {
            // By design any failure to anchor (network, TSA, git, missing key) leaves the anchor
            // pending; the run continues and the next anchoring retries at a later head.
            return new Result.Pending(sink.kind(), String.valueOf(e.getMessage()));
        }
    }

    private static ObjectNode payload(AnchorStatement s, Result r) {
        ObjectNode n = Json.MAPPER.createObjectNode();
        n.put("kind", r.kind());
        n.put("anchored_seq", s.seq());
        n.put("head_hash", s.headHash());
        switch (r) {
            case Result.Pending p -> n.put("reason", p.reason());
            case Result.Made m -> {
                switch (m.anchor()) {
                    case GitTagAnchor g -> {
                        n.put("tag", g.tagName());
                        n.put("tag_object", g.tagObjectId());
                    }
                    case TsaAnchor t -> {
                        n.put("tsa_url", t.tsaUrl().toString());
                        n.put("gen_time", t.genTime().toString());
                    }
                }
            }
        }
        return n;
    }
}
