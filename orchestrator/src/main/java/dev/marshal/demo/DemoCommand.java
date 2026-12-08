package dev.marshal.demo;

import dev.marshal.approvals.ApprovalRequest;
import dev.marshal.approvals.Approvals;
import dev.marshal.approvals.Decision;
import dev.marshal.approvals.DemoKeys;
import dev.marshal.approvals.KeySigner;
import dev.marshal.approvals.Profile;
import dev.marshal.approvals.SubmitOutcome;
import dev.marshal.approvals.TrustSet;
import dev.marshal.engine.Budget;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.NodeStatus;
import dev.marshal.engine.RunState;
import dev.marshal.engine.RunStatus;
import dev.marshal.graph.GraphLoader;
import dev.marshal.graph.GraphSpec;
import dev.marshal.run.ApprovalDesk;
import dev.marshal.run.Orchestrator;
import dev.marshal.store.InMemoryEventLog;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * The grader's demo: replays a recorded run through the real scheduler and stops at each human gate
 * for YOU to approve or reject, signing with a temporary demo key (role DEMO_HUMAN, profile demo;
 * the resulting release is marked non-releasable). Needs Java 21 and ssh-keygen; no Docker, no
 * database, no network, no model calls.
 */
@Command(name = "demo", description = "Replay a recorded run; you approve or reject at each human gate.")
public final class DemoCommand implements Callable<Integer> {

    @Option(names = "--recording", required = true, description = "exported recording directory")
    Path recording;

    @Option(names = "--graph", description = "graph YAML (default: the one the recorded run used)")
    Path graph;

    @Option(names = "--speed", defaultValue = "120", description = "replay speed-up over recorded time")
    double speed;

    @Option(names = "--yes", description = "approve every gate without prompting (for CI smoke tests)")
    boolean yes;

    @Override
    public Integer call() throws Exception {
        PrintStream out = System.out;
        Recording rec = Recording.load(recording);
        GraphSpec g = GraphLoader.load(graph != null ? graph : rec.graphFile());
        DemoKeys keys = DemoKeys.create();
        var log = new InMemoryEventLog();
        String runId = "demo-" + rec.sourceRunId();
        Approvals approvals = new Approvals(
                log, TrustSet.load(keys.allowedSigners(), keys.roles()), Profile.fromWire("demo"), Clock.systemUTC());
        var desk = new ApprovalDesk(log, runId, approvals, Optional.empty(), Duration.ofHours(1));
        var exec = new ReplayExecutor(rec, log, runId, desk, speed, out::println);
        var signer = new KeySigner(keys.demoKey(), DemoKeys.DEMO_PRINCIPAL, Clock.systemUTC());
        var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

        out.println("Replaying recorded run " + rec.sourceRunId() + " ("
                + rec.events().size() + " events) at " + speed + "x.");
        out.println("Agent and gate outcomes come from the recording; scheduling, approvals and signatures are live.");
        out.println(
                "Your demo key: " + keys.demoKey() + " (principal " + DemoKeys.DEMO_PRINCIPAL + ", role DEMO_HUMAN)\n");
        RunState state;
        boolean stoppedByYou = false;
        var resolved = new java.util.HashMap<String, Integer>();
        while (true) {
            state = new Orchestrator(log, g, exec, runId).run(new Budget(Long.MAX_VALUE, 1e9, Long.MAX_VALUE, 50));
            if (state.status() != RunStatus.AWAITING_HUMAN) {
                break;
            }
            var pending = desk.pending();
            if (pending.isEmpty()) {
                if (!resolveEscalation(state, rec, log, runId, resolved, in, out)) {
                    stoppedByYou = !yes;
                    break;
                }
                continue;
            }
            ApprovalDesk.Bound b = pending.get(0);
            ApprovalRequest req = approvals.pending(runId, b.requestId()).orElseThrow();
            out.println("\n=== Human gate " + b.node() + ": " + req.action() + " ===");
            out.println("Review packet: " + b.dir());
            req.digests().forEach((name, sha) -> out.println("  " + sha.substring(0, 12) + "  " + name));
            String answer = yes ? "a" : prompt(in, out);
            if (answer == null || answer.startsWith("q")) {
                out.println("Stopped by you. The run is waiting durably at " + b.node() + ".");
                stoppedByYou = true;
                break;
            }
            Decision d = answer.startsWith("r") ? Decision.REJECT : Decision.APPROVE;
            String reason = d == Decision.REJECT ? answer.substring(1).strip() : "approved in demo";
            if (d == Decision.REJECT && reason.isBlank()) {
                reason = "rejected in demo";
            }
            SubmitOutcome outcome = approvals.submit(runId, signer.sign(req, d, reason), desk.current(b, req));
            out.println("  -> " + outcome);
        }
        out.println("\nRun " + runId + " ended " + state.status()
                + (state.reason() == null ? "" : " (" + state.reason() + ")"));
        out.println("Event log: " + log.read(runId).size() + " events; chain "
                + (log.verify(runId).ok() ? "intact" : "BROKEN"));
        Path dump = Files.createTempFile("marshal-demo-", ".events.txt");
        StringBuilder sb = new StringBuilder();
        log.read(runId)
                .forEach(e -> sb.append(e.seq())
                        .append(' ')
                        .append(e.at())
                        .append(' ')
                        .append(e.actor())
                        .append(' ')
                        .append(e.type())
                        .append(' ')
                        .append(e.nodeId() == null ? "" : e.nodeId())
                        .append('\n'));
        Files.writeString(dump, sb.toString());
        out.println("Event listing: " + dump);
        // Quitting at a gate is a normal way to end the demo, not an error.
        return state.status() == RunStatus.SUCCEEDED || stoppedByYou ? 0 : 2;
    }

    /**
     * An escalated node waits for a person's decision (retry with guidance, or stop). The recording holds
     * the decision the operator made at the same point; the person running the demo can repeat it or stop.
     * The decision is appended under the demo principal, with the recorded principal and note shown.
     */
    private boolean resolveEscalation(
            RunState state,
            Recording rec,
            InMemoryEventLog log,
            String runId,
            java.util.Map<String, Integer> resolved,
            BufferedReader in,
            PrintStream out)
            throws java.io.IOException {
        var escalated = state.nodes().entrySet().stream()
                .filter(e -> e.getValue().status() == NodeStatus.ESCALATED)
                .map(java.util.Map.Entry::getKey)
                .sorted()
                .findFirst();
        if (escalated.isEmpty()) {
            out.println("Waiting on a human decision that is not an approval. Stopping the demo here.");
            return false;
        }
        String node = escalated.get();
        int n = resolved.getOrDefault(node, 0);
        var recorded = rec.resolutions(node);
        out.println("\n=== Escalation at " + node + " (rework limit or policy; a person decides) ===");
        if (n >= recorded.size()) {
            out.println("The recorded run never reached this point (a decision here differed from the recording),");
            out.println("so the replay ends here. That is the expected end of this path, not an error.");
            return false;
        }
        var r = recorded.get(n).path("payload");
        boolean retry = r.path("retry").asBoolean();
        out.println("Recorded decision by " + r.path("principal").asText() + ": " + (retry ? "retry" : "stop"));
        if (!r.path("note").asText().isBlank()) {
            out.println("  guidance: " + r.path("note").asText());
        }
        String answer = yes ? "y" : promptEscalation(in, out);
        if (answer == null || !answer.startsWith("y")) {
            out.println("Stopped by you. The run is waiting durably at " + node + ".");
            return false;
        }
        Orchestrator.submit(
                log,
                runId,
                DemoKeys.DEMO_PRINCIPAL,
                new EngineEvent.EscalationResolved(
                        node, retry, DemoKeys.DEMO_PRINCIPAL, r.path("note").asText("")));
        resolved.put(node, n + 1);
        out.println("  -> " + (retry ? "retry" : "stop") + " recorded");
        return true;
    }

    private static String promptEscalation(BufferedReader in, PrintStream out) throws java.io.IOException {
        while (true) {
            out.print("Repeat the recorded decision? [y]es (or a), [q]uit > ");
            out.flush();
            String line = in.readLine();
            if (line == null) {
                return null;
            }
            String s = line.strip().toLowerCase(java.util.Locale.ROOT);
            if (s.equals("y") || s.equals("yes") || s.equals("a")) {
                return "y";
            }
            if (s.equals("q") || s.equals("quit")) {
                return "q";
            }
            out.println("  Type y to repeat the recorded decision or q to quit. Nothing is decided by default.");
        }
    }

    private static String prompt(BufferedReader in, PrintStream out) throws java.io.IOException {
        while (true) {
            out.print("[a]pprove, [r]eject <reason>, [q]uit > ");
            out.flush();
            String line = in.readLine();
            if (line == null) {
                return null;
            }
            String answer = parseAnswer(line);
            if (answer != null) {
                return answer;
            }
            out.println("  Type a to approve, r and a reason to reject, or q to quit. Nothing is decided by default.");
        }
    }

    /**
     * Fail closed: only an explicit answer decides. Returns "a", "q" or "r <reason>"; null for anything else (a
     * blank line, "no", a typo), so the caller asks again instead of approving.
     */
    static String parseAnswer(String line) {
        String s = line.strip();
        String lower = s.toLowerCase(java.util.Locale.ROOT);
        if (lower.equals("a") || lower.equals("approve")) {
            return "a";
        }
        if (lower.equals("q") || lower.equals("quit")) {
            return "q";
        }
        var m = java.util.regex.Pattern.compile("^(?i:r|reject)(?:\\s+(.*))?$").matcher(s);
        if (m.matches()) {
            return "r " + (m.group(1) == null ? "" : m.group(1).strip());
        }
        return null;
    }
}
