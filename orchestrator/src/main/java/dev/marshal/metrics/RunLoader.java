package dev.marshal.metrics;

import dev.marshal.graph.GraphSpec;
import dev.marshal.host.DatabaseEnv;
import dev.marshal.store.ConnectionFactory;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.JdbcEventLog;
import java.sql.Connection;
import java.util.List;

/** Opens the deployment's event log for reporting. Reports never write: every connection is read-only. */
public final class RunLoader {

    private RunLoader() {}

    /** The log named by {@code MARSHAL_DB}; the driver rejects any write on these connections. */
    public static EventLog readOnlyLog() {
        ConnectionFactory db = DatabaseEnv.fromEnvironment();
        return new JdbcEventLog(() -> {
            Connection c = db.open();
            c.setReadOnly(true);
            return c;
        });
    }

    /**
     * Loads a run from the log into a {@link RunHistory}.
     *
     * @throws IllegalArgumentException if the run has no events */
    public static RunHistory load(EventLog log, GraphSpec graph, String runId) {
        List<Event> events = log.read(runId);
        if (events.isEmpty()) {
            throw new IllegalArgumentException("no events for run " + runId);
        }
        return RunHistory.replay(runId, recordedGraph(events, graph), events);
    }

    /**
     * The graph the run recorded at start (run.config graph_file, or graph name), if that file is available and
     * matches the hash in RunStarted; otherwise the given default. A baseline run uses its own graph.
     */
    static GraphSpec recordedGraph(List<Event> events, GraphSpec fallback) {
        var config = events.stream().filter(e -> e.type().equals("run.config")).findFirst();
        var started = events.stream()
                .filter(e -> e.type().equals("engine.RunStarted"))
                .findFirst();
        if (config.isEmpty() || started.isEmpty()) {
            return fallback;
        }
        String file = config.get()
                .payload()
                .path("graph_file")
                .asText("graph/" + config.get().payload().path("graph").asText("") + ".yaml");
        java.nio.file.Path path = java.nio.file.Path.of(file);
        if (!java.nio.file.Files.exists(path)) {
            return fallback;
        }
        GraphSpec g = dev.marshal.graph.GraphLoader.load(path);
        return g.hash().equals(started.get().payload().path("graphHash").asText()) ? g : fallback;
    }
}
