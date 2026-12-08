package dev.marshal.demo;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A recorded run, exported to a directory so it can be replayed anywhere: {@code events.jsonl} (every
 * event of the run, in order), the human review packets under {@code approval/}, and a manifest with
 * the chain head hash. Replay proves orchestration (graph, gates, approvals, recovery), not model
 * capability: agent and gate outcomes come from the recording.
 */
public record Recording(Path dir, String sourceRunId, List<JsonNode> events) {

    public static void export(EventLog log, String runId, Path runDir, Path out) {
        var report = log.verify(runId);
        if (!report.ok()) {
            throw new IllegalStateException("refusing to export a run whose chain does not verify: " + report);
        }
        try {
            Files.createDirectories(out);
            StringBuilder sb = new StringBuilder();
            List<Event> events = log.read(runId);
            for (Event e : events) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("seq", e.seq());
                m.put("at", e.at().toString());
                m.put("actor", e.actor());
                m.put("type", e.type());
                m.put("node", e.nodeId());
                m.put("attempt", e.attempt());
                m.put("model", e.modelId());
                m.put("prompt_hash", e.promptHash());
                m.put("hash", e.hash());
                m.put("payload", e.payload());
                sb.append(Json.write(m)).append('\n');
            }
            Files.writeString(out.resolve("events.jsonl"), sb.toString());
            Path approval = runDir.resolve("approval");
            if (Files.isDirectory(approval)) {
                copyTree(approval, out.resolve("approval"));
            }
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("source_run", runId);
            manifest.put("events", events.size());
            manifest.put(
                    "head_hash",
                    events.isEmpty() ? null : events.get(events.size() - 1).hash());
            manifest.put("events_sha256", Hashing.sha256(sb.toString()));
            Files.writeString(out.resolve("manifest.json"), Json.write(manifest));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Recording load(Path dir) {
        try {
            List<JsonNode> events = new ArrayList<>();
            for (String line : Files.readAllLines(dir.resolve("events.jsonl"))) {
                if (!line.isBlank()) {
                    events.add(Json.MAPPER.readTree(line));
                }
            }
            JsonNode manifest = Json.MAPPER.readTree(Files.readString(dir.resolve("manifest.json")));
            return new Recording(dir, manifest.path("source_run").asText(), List.copyOf(events));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The recorded outcome event (NodeSucceeded / NodeFailed) of a node attempt. */
    public Optional<JsonNode> outcome(String node, int attempt) {
        return events.stream()
                .filter(e -> e.path("type").asText().equals("engine.NodeSucceeded")
                        || e.path("type").asText().equals("engine.NodeFailed"))
                .filter(e -> node.equals(e.path("payload").path("node").asText())
                        && e.path("payload").path("attempt").asInt() == attempt)
                .findFirst();
    }

    /** Evidence events (agent attempt, gateway calls, gate results) recorded for a node attempt. */
    public List<JsonNode> evidence(String node, int attempt) {
        return events.stream()
                .filter(e -> node.equals(e.path("node").asText(null))
                        && e.path("attempt").asInt() == attempt)
                .filter(e -> !e.path("type").asText().startsWith("engine.")
                        && !e.path("type").asText().startsWith("approval.")
                        && !e.path("type").asText().startsWith("cmd."))
                .toList();
    }

    /** The recorded decisions on escalations of a node, in order. */
    public List<JsonNode> resolutions(String node) {
        return events.stream()
                .filter(e -> e.path("type").asText().equals("engine.EscalationResolved"))
                .filter(e -> node.equals(e.path("payload").path("node").asText()))
                .toList();
    }

    /** The graph file the recorded run used (from its run.config event), else the default graph. */
    public Path graphFile() {
        return firstOfType("run.config")
                .map(c -> c.path("payload"))
                .map(p -> p.path("graph_file").asText("graph/" + p.path("graph").asText("sdlc.v2") + ".yaml"))
                .map(Path::of)
                .filter(Files::exists)
                .orElse(Path.of("graph/sdlc.v2.yaml"));
    }

    public Optional<JsonNode> firstOfType(String type) {
        return events.stream().filter(e -> e.path("type").asText().equals(type)).findFirst();
    }

    /** Seconds between a node attempt's start and its outcome in the recording (for paced replay). */
    public double recordedSeconds(String node, int attempt) {
        Optional<JsonNode> start = events.stream()
                .filter(e -> e.path("type").asText().equals("engine.NodeStarted")
                        && node.equals(e.path("payload").path("node").asText())
                        && e.path("payload").path("attempt").asInt() == attempt)
                .findFirst();
        Optional<JsonNode> end = outcome(node, attempt);
        if (start.isEmpty() || end.isEmpty()) {
            return 0;
        }
        return (java.time.Instant.parse(end.get().path("at").asText()).toEpochMilli()
                        - java.time.Instant.parse(start.get().path("at").asText())
                                .toEpochMilli())
                / 1000.0;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (var s = Files.walk(from)) {
            for (Path p : s.sorted(Comparator.naturalOrder()).toList()) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
