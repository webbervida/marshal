package dev.marshal.store;

import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.time.Instant;
import java.util.Objects;

/**
 * An event together with the exact canonical payload text it was hashed from. Verification hashes
 * this text, never a re-serialisation of the payload, so storage formats (e.g. jsonb) cannot
 * perturb the result.
 */
record StoredEvent(Event event, String payloadCanonical) {

    StoredEvent {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(payloadCanonical, "payloadCanonical");
    }

    static StoredEvent seal(NewEvent e, long seq, Instant at, String prevHash) {
        String canonical = Json.canonical(e.payload());
        return new StoredEvent(Event.seal(e, seq, at, Hashing.sha256(canonical), prevHash), canonical);
    }
}
