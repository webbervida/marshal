package dev.marshal.run;

import com.fasterxml.jackson.core.JsonProcessingException;
import dev.marshal.engine.EngineEvent;
import dev.marshal.store.Event;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Json;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Maps engine events to and from event-log records. Only {@code engine.*} records feed the
 * scheduler; everything else in the log (gateway calls, commands, approvals detail) is audit
 * evidence that the fold ignores.
 */
public final class EventCodec {

    private static final String PREFIX = "engine.";

    private static final Map<String, Class<?>> TYPES = Arrays.stream(EngineEvent.class.getPermittedSubclasses())
            .collect(Collectors.toUnmodifiableMap(c -> PREFIX + c.getSimpleName(), Function.identity()));

    private EventCodec() {}

    public static NewEvent encode(String runId, String actor, EngineEvent e) {
        NewEvent n = NewEvent.of(runId, actor, e.type(), Json.tree(e));
        String node = Json.tree(e).path("node").asText(null);
        if (node != null) {
            n = n.withNode(node);
        }
        int attempt = Json.tree(e).path("attempt").asInt(0);
        return attempt > 0 ? n.withAttempt(attempt) : n;
    }

    public static Optional<EngineEvent> decode(Event stored) {
        Class<?> cls = TYPES.get(stored.type());
        if (cls == null) {
            return Optional.empty();
        }
        try {
            return Optional.of((EngineEvent) Json.MAPPER.treeToValue(stored.payload(), cls));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("undecodable engine event seq " + stored.seq() + ": " + e.getMessage(), e);
        }
    }
}
