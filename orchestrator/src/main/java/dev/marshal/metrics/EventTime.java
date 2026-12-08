package dev.marshal.metrics;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.store.Event;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * When the recorded fact actually happened. Gateway calls are journalled inside the attempt sandbox
 * and ingested after the attempt ends, so their {@link Event#at()} is ingestion time; newer runs
 * carry the real call time in {@code payload.called_at}. Older runs lack it, and every call of an
 * attempt then shares the ingestion timestamp.
 */
public final class EventTime {

    private EventTime() {}

    /** {@code payload.called_at} if present and a valid ISO instant, else {@link Event#at()}. */
    public static Instant of(Event e) {
        JsonNode called = e.payload().path("called_at");
        if (called.isTextual()) {
            try {
                return Instant.parse(called.asText());
            } catch (DateTimeParseException ignored) {
                // a malformed agent-side timestamp falls back to the log's own clock
            }
        }
        return e.at();
    }

    /** True if the event's time is the log's ingestion time rather than when it happened. */
    public static boolean isIngestionTime(Event e) {
        return e.type().equals("gateway.call") && !e.payload().path("called_at").isTextual();
    }
}
