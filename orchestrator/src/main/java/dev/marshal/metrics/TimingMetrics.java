package dev.marshal.metrics;

import dev.marshal.engine.NodeStatus;
import dev.marshal.graph.Stage;
import dev.marshal.metrics.Attempt.Phase;
import dev.marshal.metrics.Metric.Unit;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Wall clock, human wait, per-stage time, critical path and parallelism. A single run gets the full
 * breakdown; several runs get distributions across finished runs.
 */
final class TimingMetrics {

    private TimingMetrics() {}

    static List<Metric> of(List<RunHistory> runs) {
        return runs.size() == 1 ? single(runs.getFirst()) : pooled(runs);
    }

    /** End of the run's measured life: its last run.finished, or the last event while it is still going. */
    private static Instant end(RunHistory h) {
        return h.finished() ? h.finishedAt() : h.horizon();
    }

    static List<Window> humanWait(RunHistory h) {
        return windows(h, NodeStatus.AWAITING_APPROVAL);
    }

    private static List<Window> windows(RunHistory h, NodeStatus status) {
        return h.spans().stream()
                .filter(s -> s.status() == status)
                .map(StatusSpan::window)
                .toList();
    }

    static List<Window> running(RunHistory h) {
        return h.attempts().stream()
                .filter(a -> a.phase() == Phase.EXECUTION)
                .map(Attempt::window)
                .toList();
    }

    private static List<Metric> single(RunHistory h) {
        List<Metric> out = new ArrayList<>();
        String scope = h.finished()
                ? Population.runs(List.of(h))
                : Population.runs(List.of(h)) + " (unfinished: measured to its last event, seq "
                        + h.events().getLast().seq() + ")";
        Window life = new Window(h.startedAt(), end(h));
        Duration human = Window.coveredWithin(humanWait(h), life);
        Duration escalation = Window.coveredWithin(windows(h, NodeStatus.ESCALATED), life);
        out.add(seconds(
                "latency.wall",
                life.length(),
                "Wall clock from engine.RunStarted to the run's last run.finished.",
                scope));
        out.add(seconds(
                "latency.human_wait",
                human,
                "Time during which at least one HUMAN node was AWAITING_APPROVAL (request issued until decision).",
                scope));
        out.add(seconds(
                "latency.escalation_wait",
                escalation,
                "Time during which at least one node was ESCALATED, waiting for a person to resolve it.",
                scope));
        List<Window> waits = new ArrayList<>(humanWait(h));
        waits.addAll(windows(h, NodeStatus.ESCALATED));
        out.add(seconds(
                "latency.machine",
                life.length().minus(Window.coveredWithin(waits, life)),
                "Wall clock minus approval and escalation waits (counted once where they overlap).",
                scope));
        for (Stage stage : Stage.values()) {
            List<Attempt> inStage = h.attempts().stream()
                    .filter(a -> h.stageOf(a.node()).orElse(null) == stage)
                    .toList();
            if (inStage.isEmpty()) {
                continue;
            }
            Instant first = inStage.stream()
                    .map(Attempt::start)
                    .min(Comparator.naturalOrder())
                    .orElseThrow();
            Instant last = inStage.stream()
                    .map(Attempt::end)
                    .max(Comparator.naturalOrder())
                    .orElseThrow();
            String pop = scope + ", " + inStage.size() + " attempts of " + stage + " nodes";
            out.add(seconds(
                    "stage." + stage + ".elapsed",
                    Duration.between(first, last),
                    "From the first attempt start to the last attempt end of any node in the stage.",
                    pop));
            out.add(seconds(
                    "stage." + stage + ".busy",
                    Window.covered(inStage.stream().map(Attempt::window).toList()),
                    "Time during which at least one node of the stage was running or awaiting approval.",
                    pop));
        }
        CriticalPath cp = CriticalPath.of(h);
        out.add(new Metric(
                "critical_path",
                Durations.seconds(cp.length()),
                Unit.SECONDS,
                "Actual-time chain of last attempts that gated the run's end, from the first step's start to the last step's end.",
                scope + "; path " + cp.steps().stream().map(Attempt::node).collect(Collectors.joining(" -> ")),
                cp.steps().size()));
        Concurrency c = Concurrency.of(running(h));
        int attempts = running(h).size();
        out.add(new Metric(
                "parallelism.max",
                (double) c.max(),
                Unit.COUNT,
                "Highest number of node execution attempts running at the same instant.",
                scope,
                attempts));
        out.add(seconds(
                "parallelism.time_over_one",
                c.parallel(),
                "Total time during which more than one node execution attempt was running.",
                scope));
        return out;
    }

    private static List<Metric> pooled(List<RunHistory> runs) {
        List<RunHistory> finished = runs.stream().filter(RunHistory::finished).toList();
        List<Double> wall = finished.stream()
                .map(h -> Durations.seconds(Duration.between(h.startedAt(), h.finishedAt())))
                .toList();
        List<Double> human = finished.stream()
                .map(h -> Durations.seconds(
                        Window.coveredWithin(humanWait(h), new Window(h.startedAt(), h.finishedAt()))))
                .toList();
        String pop = Population.of("finished runs", runs);
        String def = "Wall clock from engine.RunStarted to the run's last run.finished, across finished runs.";
        String hdef = "Per-run time with a HUMAN node AWAITING_APPROVAL, across finished runs.";
        int maxParallel = runs.stream()
                .mapToInt(h -> Concurrency.of(running(h)).max())
                .max()
                .orElse(0);
        return List.of(
                new Metric(
                        "latency.wall.p50", Percentiles.of(wall, 50), Unit.SECONDS, def + " Median.", pop, wall.size()),
                new Metric(
                        "latency.wall.p95",
                        Percentiles.of(wall, 95),
                        Unit.SECONDS,
                        def + " 95th percentile.",
                        pop,
                        wall.size()),
                new Metric(
                        "latency.human_wait.p50",
                        Percentiles.of(human, 50),
                        Unit.SECONDS,
                        hdef + " Median.",
                        pop,
                        human.size()),
                new Metric(
                        "parallelism.max",
                        (double) maxParallel,
                        Unit.COUNT,
                        "Highest number of node execution attempts running at the same instant in any run.",
                        Population.runs(runs),
                        runs.size()));
    }

    private static Metric seconds(String name, Duration d, String definition, String population) {
        return new Metric(name, Durations.seconds(d), Unit.SECONDS, definition, population, 1);
    }
}
