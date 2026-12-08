package dev.marshal.demo;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.engine.Command;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.FailureKind;
import dev.marshal.engine.RunState;
import dev.marshal.engine.Usage;
import dev.marshal.graph.NodeSpec;
import dev.marshal.run.ApprovalDesk;
import dev.marshal.run.NodeExecutor;
import dev.marshal.store.EventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.store.Provenance;
import dev.marshal.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Executes a run from a {@link Recording}: agent and gate outcomes (and their evidence) are replayed,
 * while the scheduler, the event log, the approvals and every signature are real. Each replayed event
 * is marked {@code provenance=replay}. A node attempt that the recording does not contain (because the
 * person at the keyboard steered the run somewhere new) fails honestly instead of being invented.
 */
public final class ReplayExecutor implements NodeExecutor {

    private final Recording rec;
    private final EventLog log;
    private final String runId;
    private final ApprovalDesk desk;
    private final double speedup;
    private final Consumer<String> narrator;

    public ReplayExecutor(
            Recording rec, EventLog log, String runId, ApprovalDesk desk, double speedup, Consumer<String> narrator) {
        this.rec = rec;
        this.log = log;
        this.runId = runId;
        this.desk = desk;
        this.speedup = speedup;
        this.narrator = narrator;
    }

    @Override
    public EngineEvent start(Command.StartNode c) {
        Optional<JsonNode> outcome = rec.outcome(c.node(), c.attempt());
        if (outcome.isEmpty()) {
            narrator.accept(
                    "  " + c.node() + "#" + c.attempt() + ": not in the recording (the run took a new path) -> fails");
            return new EngineEvent.NodeFailed(
                    c.node(),
                    c.attempt(),
                    FailureKind.POLICY,
                    null,
                    "replay: no recorded outcome for " + c.node() + "#" + c.attempt(),
                    Usage.NONE);
        }
        pace(rec.recordedSeconds(c.node(), c.attempt()));
        for (JsonNode ev : rec.evidence(c.node(), c.attempt())) {
            log.append(NewEvent.of(
                            runId,
                            ev.path("actor").asText("replay"),
                            ev.path("type").asText(),
                            ev.path("payload"))
                    .withNode(c.node())
                    .withAttempt(c.attempt())
                    .withProvenance(Provenance.REPLAY));
        }
        try {
            Class<? extends EngineEvent> type =
                    outcome.get().path("type").asText().equals("engine.NodeSucceeded")
                            ? EngineEvent.NodeSucceeded.class
                            : EngineEvent.NodeFailed.class;
            EngineEvent e = Json.MAPPER.treeToValue(outcome.get().path("payload"), type);
            narrator.accept("  " + c.node() + "#" + c.attempt() + " "
                    + (e instanceof EngineEvent.NodeSucceeded ? "succeeded" : "failed") + " (recorded "
                    + Math.round(rec.recordedSeconds(c.node(), c.attempt())) + " s)");
            return e;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @Override
    public EngineEvent compensate(Command.Compensate c) {
        return new EngineEvent.CompensationDone(c.node(), c.attempt());
    }

    @Override
    public void cancel(Command.CancelNode c) {}

    @Override
    public void requestApproval(Command.RequestApproval c) {
        Path dir = rec.dir().resolve("approval").resolve(c.node() + "-" + c.attempt());
        List<String> files = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (var s = Files.walk(dir)) {
                s.filter(Files::isRegularFile)
                        .sorted()
                        .forEach(p -> files.add(dir.relativize(p).toString()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        desk.open(c, dir, files, c.graphHash());
    }

    @Override
    public void escalate(Command.Escalate c) {
        narrator.accept("  ESCALATED " + c.node() + ": " + c.reason());
    }

    @Override
    public List<EngineEvent> poll(RunState state) {
        return desk.translate();
    }

    @Override
    public List<EngineEvent> afterSuccess(EngineEvent.NodeSucceeded e, RunState state) {
        if (!e.node().equals("D2")) {
            return List.of();
        }
        return rec.firstOfType("engine.TasksSpliced")
                .map(t -> {
                    try {
                        List<NodeSpec> tasks = new ArrayList<>();
                        for (JsonNode n : t.path("payload").path("tasks")) {
                            tasks.add(Json.MAPPER.treeToValue(n, NodeSpec.class));
                        }
                        return List.<EngineEvent>of(new EngineEvent.TasksSpliced(
                                "IMPL",
                                tasks,
                                state.previewSplice("IMPL", tasks).hash()));
                    } catch (IOException ex) {
                        throw new UncheckedIOException(ex);
                    }
                })
                .orElse(List.of());
    }

    private void pace(double recordedSeconds) {
        long ms = (long) (recordedSeconds * 1000 / speedup);
        if (ms > 0) {
            try {
                Thread.sleep(Math.min(ms, 15_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
