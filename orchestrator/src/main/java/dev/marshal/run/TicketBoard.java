package dev.marshal.run;

import dev.marshal.store.EventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * File-backed ticket adapter (the {@code TicketSource} production path would be Jira REST; we assume
 * no Jira access). Status transitions and comments go to a JSON-lines file beside the run and to the
 * event log, so the ticket's history links to the run's evidence.
 */
public final class TicketBoard {

    /** To Do -> In Progress -> In Review -> Ready for Release. */
    public static final List<String> WORKFLOW = List.of("To Do", "In Progress", "In Review", "Ready for Release");

    private final String key;
    private final String runId;
    private final Path file;
    private final EventLog log;
    private final Clock clock;
    private String status = "To Do";

    public TicketBoard(String key, String runId, Path runDir, EventLog log, Clock clock) {
        this.key = key;
        this.runId = runId;
        this.file = runDir.resolve("ticket-" + key + ".jsonl");
        this.log = log;
        this.clock = clock;
    }

    public String key() {
        return key;
    }

    public synchronized void transition(String to, String why) {
        int from = WORKFLOW.indexOf(status);
        int target = WORKFLOW.indexOf(to);
        if (target < 0 || target <= from) {
            return; // transitions only move forward; repeats are no-ops
        }
        write("transition", Map.of("from", status, "to", to, "why", why));
        status = to;
    }

    public synchronized void comment(String text) {
        write("comment", Map.of("author", "marshal", "text", text));
    }

    private void write(String kind, Map<String, Object> body) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("at", clock.instant().toString());
        line.put("ticket", key);
        line.put("run", runId);
        line.put("kind", kind);
        line.putAll(body);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, Json.write(line) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        log.append(NewEvent.of(runId, "orchestrator", "ticket." + kind, Json.tree(line)));
    }
}
