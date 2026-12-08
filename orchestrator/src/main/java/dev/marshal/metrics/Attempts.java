package dev.marshal.metrics;

import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.NodeStatus;
import dev.marshal.graph.NodeSpec;
import dev.marshal.metrics.Attempt.Outcome;
import dev.marshal.metrics.Attempt.Phase;
import dev.marshal.store.Event;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Derives {@link Attempt}s from status spans, joined with the audit records of each attempt. */
final class Attempts {

    private Attempts() {}

    static List<Attempt> derive(List<StatusSpan> spans, List<Event> events, Map<String, NodeSpec> catalog) {
        Map<String, Integer> starts = new HashMap<>();
        Set<String> compensated = new HashSet<>();
        Map<String, List<AgentSession>> sessions = new HashMap<>();
        Set<String> seenSessions = new HashSet<>();
        for (Event e : events) {
            String key = key(e.nodeId(), e.attempt());
            switch (e.type()) {
                case "engine.NodeStarted" -> starts.merge(key, 1, Integer::sum);
                case "saga.compensated" -> compensated.add(key);
                case "agent.attempt" -> {
                    if (seenSessions.add(key + "\u0000" + e.payloadHash())) {
                        sessions.computeIfAbsent(key, k -> new ArrayList<>()).add(AgentSession.of(e));
                    }
                }
                default -> {}
            }
        }
        List<Attempt> out = new ArrayList<>();
        for (StatusSpan s : spans) {
            String key = key(s.node(), s.attempt());
            if (s.status() == NodeStatus.RUNNING) {
                out.add(new Attempt(
                        s.node(),
                        s.attempt(),
                        Phase.EXECUTION,
                        s.from(),
                        s.to(),
                        executionOutcome(s),
                        executionDetail(s),
                        compensated.contains(key),
                        starts.getOrDefault(key, 0),
                        sessions.getOrDefault(key, List.of())));
            } else if (s.status() == NodeStatus.AWAITING_APPROVAL) {
                out.add(new Attempt(
                        s.node(),
                        s.attempt(),
                        Phase.APPROVAL,
                        s.from(),
                        s.to(),
                        approvalOutcome(s),
                        approvalDetail(s),
                        false,
                        0,
                        List.of()));
            }
        }
        return out;
    }

    private static String key(String node, int attempt) {
        return node + "#" + attempt;
    }

    private static Outcome executionOutcome(StatusSpan s) {
        return switch (s.endedBy()) {
            case null -> Outcome.IN_PROGRESS;
            case EngineEvent.NodeSucceeded ok
            when ok.node().equals(s.node()) && ok.attempt() == s.attempt() -> Outcome.SUCCEEDED;
            case EngineEvent.NodeFailed f
            when f.node().equals(s.node()) && f.attempt() == s.attempt() -> Outcome.FAILED;
            default -> Outcome.CANCELLED;
        };
    }

    private static String executionDetail(StatusSpan s) {
        return switch (s.endedBy()) {
            case EngineEvent.NodeFailed f when f.node().equals(s.node()) -> f.kind() + ": " + nullToEmpty(f.feedback());
            case null -> "";
            case EngineEvent.NodeSucceeded ok when ok.node().equals(s.node()) -> "";
            default -> "cancelled by " + s.endedBy().type();
        };
    }

    private static Outcome approvalOutcome(StatusSpan s) {
        return switch (s.endedBy()) {
            case null -> Outcome.IN_PROGRESS;
            case EngineEvent.ApprovalGranted g -> Outcome.SUCCEEDED;
            case EngineEvent.ApprovalRejected r -> Outcome.FAILED;
            default -> Outcome.CANCELLED;
        };
    }

    private static String approvalDetail(StatusSpan s) {
        return switch (s.endedBy()) {
            case EngineEvent.ApprovalGranted g -> "granted by " + g.principal();
            case EngineEvent.ApprovalRejected r -> "rejected by " + r.principal() + ": " + nullToEmpty(r.reason());
            case EngineEvent.ApprovalExpired x -> "approval expired";
            case null -> "";
            default -> "ended by " + s.endedBy().type();
        };
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
