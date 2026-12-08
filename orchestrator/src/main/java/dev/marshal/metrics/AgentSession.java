package dev.marshal.metrics;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.store.Event;
import java.util.ArrayList;
import java.util.List;

/**
 * One headless agent session, read from an {@code agent.attempt} record. Normally one per agent
 * attempt; more than one only if the attempt was re-executed after a crash, which spends tokens again.
 *
 * @param tokensIn input tokens including cache creation, excluding cache reads (as recorded)
 */
public record AgentSession(
        long seq,
        String node,
        int attempt,
        String role,
        String requestedModel,
        List<String> modelsUsed,
        String effort,
        String outcome,
        int turns,
        long tokensIn,
        long tokensOut,
        long cacheRead,
        double listPriceUsd,
        long seconds) {

    public AgentSession {
        modelsUsed = List.copyOf(modelsUsed);
    }

    static AgentSession of(Event e) {
        JsonNode p = e.payload();
        List<String> used = new ArrayList<>();
        p.path("models_used").forEach(m -> used.add(m.asText()));
        return new AgentSession(
                e.seq(),
                e.nodeId(),
                e.attempt(),
                p.path("role").asText(""),
                p.path("requested_model").asText(""),
                used,
                p.path("effort").asText(""),
                p.path("outcome").asText(""),
                p.path("turns").asInt(),
                p.path("tokens_in").asLong(),
                p.path("tokens_out").asLong(),
                p.path("cache_read").asLong(),
                p.path("list_price_usd").asDouble(),
                p.path("seconds").asLong());
    }

    /** Billable tokens, the same quantity the engine's {@code Usage.tokens} records. */
    public long tokens() {
        return tokensIn + tokensOut;
    }
}
