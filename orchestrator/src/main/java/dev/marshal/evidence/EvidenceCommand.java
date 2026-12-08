package dev.marshal.evidence;

import dev.marshal.graph.GraphLoader;
import dev.marshal.graph.GraphSpec;
import dev.marshal.metrics.RunHistory;
import dev.marshal.metrics.RunLoader;
import dev.marshal.store.EventLog;
import dev.marshal.store.VerifyReport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** {@code marshal evidence}: a single self-contained HTML report of runs, built read-only from the event log. */
@Command(
        name = "evidence",
        mixinStandardHelpOptions = true,
        description = "Write a self-contained HTML evidence report for runs (read-only; no network references).")
public final class EvidenceCommand implements Callable<Integer> {

    @Spec
    CommandSpec spec;

    @Option(names = "--run", required = true, description = "run id; repeat for several runs")
    List<String> runs;

    @Option(names = "--out", required = true, description = "HTML file to write")
    Path out;

    @Option(names = "--graph", defaultValue = "graph/sdlc.v1.yaml", description = "graph the runs were started with")
    Path graph;

    @Override
    public Integer call() throws IOException {
        GraphSpec g = GraphLoader.load(graph);
        EventLog log = RunLoader.readOnlyLog();
        List<RunHistory> histories =
                runs.stream().map(r -> RunLoader.load(log, g, r)).toList();
        Map<String, VerifyReport> chains = new LinkedHashMap<>();
        runs.forEach(r -> chains.put(r, log.verify(r)));
        String html =
                EvidenceDocument.render(histories, chains, Clock.systemUTC().instant());
        Path parent = out.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(out, html, StandardCharsets.UTF_8);
        spec.commandLine().getOut().printf("wrote %s (%,d bytes)%n", out, Files.size(out));
        chains.values().stream()
                .filter(c -> !c.ok())
                .forEach(c -> spec.commandLine()
                        .getErr()
                        .println("WARNING: " + c.runId() + " chain " + EvidenceDocument.chain(c)));
        return chains.values().stream().allMatch(VerifyReport::ok) ? 0 : 1;
    }
}
