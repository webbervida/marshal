package dev.marshal.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EventTest {
    private static final Instant AT = Instant.parse("2026-12-03T10:15:30.123456Z");

    @Test
    void hashIsSha256OfTheDocumentedCanonicalHeader() {
        NewEvent n = NewEvent.of("run-1", "orchestrator", "run.started", Json.tree(Map.of("b", 2, "a", 1)));
        Event e = Event.seal(n, 1, AT, Hashing.canonical(n.payload()), Event.GENESIS_HASH);

        String header = "{\"actor\":\"orchestrator\",\"at\":\"2026-12-03T10:15:30.123456Z\",\"attempt\":0,"
                + "\"modelId\":null,\"nodeId\":null,\"payloadHash\":\"" + Hashing.sha256("{\"a\":1,\"b\":2}") + "\","
                + "\"prevHash\":\"" + "0".repeat(64) + "\",\"promptHash\":null,\"provenance\":\"live\","
                + "\"runId\":\"run-1\",\"seq\":1,\"type\":\"run.started\"}";
        assertThat(e.hash()).isEqualTo(Hashing.sha256(header)).isEqualTo(e.computeHash());
    }

    @Test
    void rejectsSubMicrosecondTimestamps() {
        NewEvent n = NewEvent.of("run-1", "orchestrator", "t", Json.tree(Map.of()));
        assertThatThrownBy(() -> Event.seal(n, 1, AT.plusNanos(1), Hashing.sha256("p"), Event.GENESIS_HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("microsecond");
    }

    @Test
    void newEventRejectsBadInput() {
        assertThatThrownBy(() -> NewEvent.of(" ", "a", "t", Json.tree(Map.of())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NewEvent.of("r", "a", "t", null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> NewEvent.of("r", "a", "t", Json.tree(Map.of())).withAttempt(-1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NewEvent.of("r", "a", "t", Json.tree(Map.of())).withPromptHash("nothex"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void provenanceWireFormIsStrict() {
        assertThat(Provenance.fromWire("replay")).isEqualTo(Provenance.REPLAY);
        assertThatThrownBy(() -> Provenance.fromWire("LIVE")).isInstanceOf(IllegalArgumentException.class);
    }
}
