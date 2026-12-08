package dev.marshal.metrics;

import dev.marshal.graph.GraphLoader;
import dev.marshal.graph.GraphSpec;
import dev.marshal.store.EventLog;
import dev.marshal.util.Json;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** {@code marshal metrics}: run metrics computed only from the event log, which it opens read-only. */
@Command(
        name = "metrics",
        mixinStandardHelpOptions = true,
        description = "Compute reliability, latency, governance and cost metrics from runs' event logs (read-only).")
public final class MetricsCommand implements Callable<Integer> {

    @Spec
    CommandSpec spec;

    @Option(names = "--run", required = true, description = "run id; repeat for several runs")
    List<String> runs;

    @Option(names = "--graph", defaultValue = "graph/sdlc.v1.yaml", description = "graph the runs were started with")
    Path graph;

    @Option(names = "--json", description = "print the report as JSON")
    boolean json;

    @Override
    public Integer call() {
        GraphSpec g = GraphLoader.load(graph);
        EventLog log = RunLoader.readOnlyLog();
        MetricsReport report = MetricsReport.of(
                runs.stream().map(r -> RunLoader.load(log, g, r)).toList());
        PrintWriter out = spec.commandLine().getOut();
        if (json) {
            out.println(Json.write(report));
        } else {
            print(report, out);
        }
        out.flush();
        return 0;
    }

    static void print(MetricsReport report, PrintWriter out) {
        for (RunOutcome o : report.runs()) {
            out.printf(
                    "run %s: %s%s%s  (%d events)%n",
                    o.runId(),
                    o.status(),
                    o.reason() == null ? "" : " - " + o.reason(),
                    o.humanRescued() ? ", human rescue" : "",
                    o.events());
            if (o.replayError() != null) {
                out.println(
                        "  WARNING: replay stopped at " + o.replayError() + "; metrics cover the run only up to there");
            }
        }
        for (MetricsReport.Scope scope : report.scopes()) {
            out.println();
            out.println("== " + scope.name());
            for (Metric m : scope.metrics()) {
                out.printf(
                        "  %-44s %14s  n=%-5d %s%n      %s%n",
                        m.name(), m.display(), m.n(), m.population(), m.definition());
            }
        }
    }
}
