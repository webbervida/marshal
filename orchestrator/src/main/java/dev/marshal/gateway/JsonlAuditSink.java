package dev.marshal.gateway;

import dev.marshal.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Append-only JSON-lines sink. The gateway runs as a separate process (an MCP server launched by
 * the agent runtime), so it writes a local journal that the orchestrator ingests into the event log.
 */
public final class JsonlAuditSink implements AuditSink {
    private final Path file;

    public JsonlAuditSink(Path file) {
        this.file = file;
    }

    @Override
    public synchronized void record(String type, Map<String, Object> payload) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("at", Instant.now().toString());
        line.put("type", type);
        line.put("payload", payload);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(
                    file,
                    Json.write(line) + "\n",
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,
                    StandardOpenOption.SYNC);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
