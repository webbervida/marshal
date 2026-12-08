package dev.marshal.metrics;

import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.NodeStatus;
import dev.marshal.graph.NodeKind;
import dev.marshal.metrics.Attempt.Outcome;
import dev.marshal.metrics.Attempt.Phase;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** First-pass, retry, rollback, recovery time and escalation. */
final class ReliabilityMetrics {

    /** Node statuses in which a node waits on a person: a signature, an escalation decision, or a resume. */
    private static final Set<NodeStatus> HUMAN_WAIT =
            Set.of(NodeStatus.AWAITING_APPROVAL, NodeStatus.ESCALATED, NodeStatus.STOPPED_SAFE);

    private ReliabilityMetrics() {}

    static List<Metric> of(List<RunHistory> runs) {
        List<Metric> out = new ArrayList<>();
        out.add(firstPass(runs));
        out.add(retries(runs));
        out.addAll(rollbacks(runs));
        out.addAll(mttr(runs));
        out.addAll(escalations(runs));
        return out;
    }

    private static List<Attempt> executions(RunHistory h) {
        return h.attempts().stream().filter(a -> a.phase() == Phase.EXECUTION).toList();
    }

    private static Metric firstPass(List<RunHistory> runs) {
        long decided = 0;
        long passed = 0;
        for (RunHistory h : runs) {
            Map<String, Optional<Attempt>> first = executions(h).stream()
                    .collect(Collectors.groupingBy(
                            Attempt::node, Collectors.minBy(Comparator.comparingInt(Attempt::attempt))));
            for (Optional<Attempt> a : first.values()) {
                if (a.orElseThrow().outcome() != Outcome.IN_PROGRESS) {
                    decided++;
                    passed += a.orElseThrow().outcome() == Outcome.SUCCEEDED ? 1 : 0;
                }
            }
        }
        return Metric.ratio(
                "node.first_pass_rate",
                passed,
                decided,
                "Share of executed nodes whose first attempt succeeded (a cancelled first attempt counts as not passed).",
                Population.of("nodes with a decided first execution attempt (HUMAN approvals excluded)", runs));
    }

    private static Metric retries(List<RunHistory> runs) {
        long total = 0;
        long beyondFirst = 0;
        for (RunHistory h : runs) {
            List<Attempt> ex = executions(h);
            Map<String, Integer> first =
                    ex.stream().collect(Collectors.toMap(Attempt::node, Attempt::attempt, Math::min));
            total += ex.size();
            beyondFirst +=
                    ex.stream().filter(a -> a.attempt() > first.get(a.node())).count();
        }
        return Metric.ratio(
                "node.retry_frequency",
                beyondFirst,
                total,
                "Execution attempts beyond each node's first (retries and rework re-runs) divided by all execution attempts.",
                Population.of("execution attempts accepted by the scheduler", runs));
    }

    private static List<Metric> rollbacks(List<RunHistory> runs) {
        long compensations = 0;
        long failedAgent = 0;
        for (RunHistory h : runs) {
            compensations += h.audit("saga.compensated").stream()
                    .map(e -> e.nodeId() + "#" + e.attempt())
                    .distinct()
                    .count();
            failedAgent += executions(h).stream()
                    .filter(a -> a.outcome() == Outcome.FAILED && kind(h, a.node()) == NodeKind.AGENT)
                    .count();
        }
        String pop = Population.of("failed AGENT execution attempts", runs);
        return List.of(
                Metric.ratio(
                        "rollback.frequency",
                        compensations,
                        failedAgent,
                        "Distinct saga.compensated records (attempt sandboxes rolled back) per failed agent attempt; "
                                + "stops also compensate, so this can exceed 100%.",
                        pop),
                Metric.count(
                        "rollback.count",
                        compensations,
                        "Distinct node attempts rolled back by saga compensation.",
                        Population.runs(runs),
                        compensations));
    }

    /**
     * For each failure the scheduler accepted, time until that node next succeeded, minus time spent
     * waiting on a person by the node or anything upstream of it.
     */
    private static List<Metric> mttr(List<RunHistory> runs) {
        List<Double> samples = new ArrayList<>();
        long unrecovered = 0;
        for (RunHistory h : runs) {
            for (StatusSpan f : h.spans()) {
                if (!(f.endedBy() instanceof EngineEvent.NodeFailed nf)
                        || !nf.node().equals(f.node())) {
                    continue;
                }
                Optional<StatusSpan> recovery = h.spans().stream()
                        .filter(s -> s.node().equals(f.node())
                                && s.status() == NodeStatus.SUCCEEDED
                                && s.startSeq() > f.endSeq())
                        .findFirst();
                if (recovery.isEmpty()) {
                    unrecovered++;
                    continue;
                }
                Window outage = new Window(f.to(), recovery.get().from());
                Set<String> path = h.selfAndUpstream(f.node());
                List<Window> waits = h.spans().stream()
                        .filter(s -> HUMAN_WAIT.contains(s.status()) && path.contains(s.node()))
                        .map(StatusSpan::window)
                        .toList();
                Duration machine = outage.length().minus(Window.coveredWithin(waits, outage));
                samples.add(Durations.seconds(machine));
            }
        }
        String def =
                "Time from a failure the scheduler accepted (NodeFailed) to that node's next success, excluding time the "
                        + "node or anything upstream of it waited on a person (approval, escalation, resume).";
        String pop = Population.of("recovered node failures", runs);
        return List.of(
                new Metric(
                        "mttr.p50",
                        Percentiles.of(samples, 50),
                        Metric.Unit.SECONDS,
                        def + " Median.",
                        pop,
                        samples.size()),
                new Metric(
                        "mttr.p95",
                        Percentiles.of(samples, 95),
                        Metric.Unit.SECONDS,
                        def + " 95th percentile (nearest rank).",
                        pop,
                        samples.size()),
                Metric.count(
                        "mttr.unrecovered",
                        unrecovered,
                        "Accepted node failures with no later success of that node (yet).",
                        Population.runs(runs),
                        unrecovered + samples.size()));
    }

    private static List<Metric> escalations(List<RunHistory> runs) {
        long escalated = 0;
        long escalatedNodes = 0;
        long attempted = 0;
        for (RunHistory h : runs) {
            List<StatusSpan> esc = h.spans().stream()
                    .filter(s -> s.status() == NodeStatus.ESCALATED)
                    .toList();
            escalated += esc.size();
            escalatedNodes += esc.stream().map(StatusSpan::node).distinct().count();
            attempted += h.attempts().stream().map(Attempt::node).distinct().count();
        }
        return List.of(
                Metric.ratio(
                        "escalation.rate",
                        escalatedNodes,
                        attempted,
                        "Share of attempted nodes that escalated to a human at least once.",
                        Population.of("nodes with at least one attempt", runs)),
                Metric.count(
                        "escalation.count",
                        escalated,
                        "Times any node entered ESCALATED.",
                        Population.runs(runs),
                        escalated));
    }

    private static NodeKind kind(RunHistory h, String node) {
        return h.nodes().containsKey(node) ? h.nodes().get(node).kind() : null;
    }
}
