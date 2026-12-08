package dev.marshal.metrics;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.store.Event;
import java.time.Instant;
import java.util.List;

/**
 * A tool call the gateway refused ({@code gateway.call} with verdict DENY).
 *
 * @param at when the call was made ({@link EventTime#of}), which for older runs is ingestion time
 * @param target the path or directory argument, if the call had one; empty otherwise
 */
public record Denial(long seq, Instant at, String node, int attempt, String rule, String tool, String target) {

    /** Rule whose denials are attempts to touch protected paths (frozen contract, policy, build config). */
    public static final String PROTECTED_PATHS = "SEC-03";

    /** Distinct denials of the run, in log order. */
    public static List<Denial> of(RunHistory h) {
        return h.audit("gateway.call").stream()
                .filter(e -> "DENY".equals(e.payload().path("verdict").asText()))
                .map(Denial::from)
                .toList();
    }

    private static Denial from(Event e) {
        JsonNode p = e.payload();
        JsonNode args = p.path("args");
        String target = args.path("path").isTextual()
                ? args.path("path").asText()
                : args.path("dir").isTextual() ? args.path("dir").asText() : "";
        return new Denial(
                e.seq(),
                EventTime.of(e),
                e.nodeId(),
                e.attempt(),
                p.path("rule").asText("unknown"),
                p.path("tool").asText(""),
                target);
    }
}
