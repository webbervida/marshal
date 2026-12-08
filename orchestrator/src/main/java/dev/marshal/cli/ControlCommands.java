package dev.marshal.cli;

import dev.marshal.approvals.OperatorSignatures;
import dev.marshal.approvals.TrustSet;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.NodeState;
import dev.marshal.engine.RunState;
import dev.marshal.graph.GraphLoader;
import dev.marshal.host.DatabaseEnv;
import dev.marshal.run.Orchestrator;
import dev.marshal.store.EventLog;
import dev.marshal.store.JdbcEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Json;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;

/**
 * Operator controls. Each appends one engine event to the run's log; the running loop (or the next
 * {@code marshal run}) folds it. None of them can approve anything: approvals are signed separately.
 *
 * <p>Stop, resume and resolve change a run's course, so each must be signed with a registered key. The
 * signed statement is recorded first ({@code operator.command}), and the engine event is attributed to the
 * actor that the signer's role implies: a person's key records as {@code human:<principal>}, the scripted CI
 * key as {@code ci:<principal>}. The operating-system user is never used.
 */
final class ControlCommands {

    private ControlCommands() {}

    /** Who is signing: the key and the trust set it is registered in. */
    static final class Signer {
        @Option(
                names = "--key",
                required = true,
                description = "signing key: a private key, or a .pub whose private half is in ssh-agent")
        Path key;

        @Option(
                names = "--principal",
                description = "principal to sign as (default: the one the key is registered for)")
        String principal;

        @Option(
                names = "--allowed-signers",
                defaultValue = "${env:MARSHAL_ALLOWED_SIGNERS}",
                description = "allowed_signers file (default: env MARSHAL_ALLOWED_SIGNERS)")
        Path allowedSigners;

        @Option(
                names = "--roles",
                defaultValue = "${env:MARSHAL_ROLES}",
                description = "roles JSON file (default: env MARSHAL_ROLES)")
        Path roles;

        /**
         * Signs {@code statement} (plus the run, the command and the time) and records it; returns the actor to
         * attribute the engine event to.
         */
        String signAndRecord(EventLog log, String run, String command, Map<String, Object> statement) {
            if (allowedSigners == null || roles == null) {
                throw new IllegalArgumentException("--allowed-signers and --roles are required (or set "
                        + "MARSHAL_ALLOWED_SIGNERS and MARSHAL_ROLES)");
            }
            Map<String, Object> full = new LinkedHashMap<>(statement);
            full.put("run", run);
            full.put("command", command);
            full.put("at", Instant.now().toString());
            TrustSet trust = TrustSet.load(allowedSigners, roles);
            // Judged against the run's own trust set and profile, never files the caller chose.
            dev.marshal.approvals.Profile profile = dev.marshal.approvals.RunTrust.recordedProfile(log, run)
                    .orElseThrow(() -> new IllegalStateException("run " + run + " recorded no approval profile"));
            dev.marshal.approvals.RunTrust.requireSame(log, run, trust, profile, false);
            OperatorSignatures.Signed signed = OperatorSignatures.sign(trust, key, principal, full);
            if (!profile.admits(signed.role(), dev.marshal.approvals.Role.HUMAN)) {
                throw new IllegalStateException(signed.principal() + " (" + signed.role()
                        + ") cannot issue operator commands under profile " + profile.wire());
            }
            log.append(NewEvent.of(run, signed.actor(), "operator.command", Json.tree(signed.eventPayload())));
            return signed.actor();
        }
    }

    @Command(name = "stop", description = "Request a safe stop: running attempts are cancelled and compensated.")
    static final class Stop implements Callable<Integer> {
        @Option(names = "--run", required = true)
        String run;

        @Option(names = "--reason", defaultValue = "operator stop")
        String reason;

        @Mixin
        Signer signer;

        @Override
        public Integer call() {
            var log = new JdbcEventLog(DatabaseEnv.fromEnvironment());
            String actor = signer.signAndRecord(log, run, "stop", Map.of("reason", reason));
            Orchestrator.submit(log, run, actor, new EngineEvent.StopRequested(reason + " (by " + actor + ")"));
            System.out.println("stop requested for " + run);
            return 0;
        }
    }

    @Command(name = "resume", description = "Mark a STOPPED_SAFE run resumable; then `marshal run` continues it.")
    static final class Resume implements Callable<Integer> {
        @Option(names = "--run", required = true)
        String run;

        @Mixin
        Signer signer;

        @Override
        public Integer call() {
            var log = new JdbcEventLog(DatabaseEnv.fromEnvironment());
            String actor = signer.signAndRecord(log, run, "resume", Map.of());
            Orchestrator.submit(log, run, actor, new EngineEvent.ResumeRequested(actor));
            System.out.println(
                    "resume requested for " + run + "; continue with `marshal run --run-id " + run + " ...`");
            return 0;
        }
    }

    @Command(
            name = "resolve",
            description = "Decide an escalated node: retry it (optionally with guidance) or stop the run.")
    static final class Resolve implements Callable<Integer> {
        @Option(names = "--run", required = true)
        String run;

        @Option(names = "--node", required = true)
        String node;

        @ArgGroup(exclusive = true, multiplicity = "1")
        Choice choice;

        static final class Choice {
            @Option(names = "--retry")
            boolean retry;

            @Option(names = "--stop")
            boolean stop;
        }

        @Option(names = "--note", defaultValue = "", description = "guidance passed to the agent as feedback")
        String note;

        @Mixin
        Signer signer;

        @Override
        public Integer call() {
            var log = new JdbcEventLog(DatabaseEnv.fromEnvironment());
            String actor = signer.signAndRecord(
                    log, run, "resolve", Map.of("node", node, "retry", choice.retry, "note", note));
            Orchestrator.submit(log, run, actor, new EngineEvent.EscalationResolved(node, choice.retry, actor, note));
            System.out.println((choice.retry ? "retry" : "stop") + " recorded for " + run + "/" + node);
            return 0;
        }
    }

    @Command(name = "status", description = "Show a run's state, rebuilt from its event log.")
    static final class Status implements Callable<Integer> {
        @Option(names = "--run", required = true)
        String run;

        @Option(names = "--graph", description = "graph YAML (default: the one the run recorded in run.config)")
        Path graph;

        @Override
        public Integer call() {
            var log = new JdbcEventLog(DatabaseEnv.fromEnvironment());
            Path g = graph != null
                    ? graph
                    : log.read(run).stream()
                            .filter(e -> e.type().equals("run.config"))
                            .findFirst()
                            .map(e -> Path.of(e.payload().path("graph_file").asText("graph/sdlc.v1.yaml")))
                            .orElse(Path.of("graph/sdlc.v1.yaml"));
            RunState s = Orchestrator.rebuild(log, GraphLoader.load(g), run);
            System.out.println(run + ": " + s.status() + (s.reason() == null ? "" : " (" + s.reason() + ")") + "  used="
                    + s.used() + " retries=" + s.retriesUsed());
            for (String id : s.graph().topologicalOrder()) {
                NodeState n = s.node(id);
                System.out.printf(
                        "  %-5s %-18s attempt=%d v%d %s%n",
                        id,
                        n.status(),
                        n.attempt(),
                        n.version(),
                        n.level() == dev.marshal.engine.Fallback.STANDARD ? "" : n.level());
            }
            System.out.println("chain: " + (log.verify(run).ok() ? "intact" : log.verify(run)));
            return 0;
        }
    }

    @Command(
            name = "external",
            description = "Record a change another team made (applied by the run at a safe point, then re-planned).")
    static final class External implements Callable<Integer> {
        @Option(names = "--run", required = true)
        String run;

        @Option(names = "--ctx", required = true, description = "CTX:upstream | CTX:platform-catalog | CTX:house-rules")
        String ctx;

        @Option(names = "--patch", required = true, description = "the other team's change, as a git patch")
        Path patch;

        @Option(names = "--actor", required = true, description = "who made it, e.g. colleague:alex or team:platform")
        String actor;

        @Option(names = "--summary", required = true)
        String summary;

        @Override
        public Integer call() throws Exception {
            if (!ctx.matches("CTX:[a-z-]+")) {
                throw new IllegalArgumentException("--ctx must look like CTX:name");
            }
            var log = new JdbcEventLog(DatabaseEnv.fromEnvironment());
            String blob = log.putBlob(java.nio.file.Files.readAllBytes(patch));
            log.append(dev.marshal.store.NewEvent.of(
                    run,
                    actor,
                    "external.change.requested",
                    dev.marshal.util.Json.tree(
                            java.util.Map.of("ctx", ctx, "actor", actor, "summary", summary, "patch", blob))));
            System.out.println("recorded; the run applies it at its next safe point and re-plans on " + ctx);
            return 0;
        }
    }

    @Command(
            name = "await",
            description =
                    "Wait until a person decides something in a run (an approval, a rejection, or a signed operator "
                            + "command), or until the timeout; then exit so the run can be continued. Appends nothing.")
    static final class Await implements Callable<Integer> {
        static final java.util.Set<String> DECISIONS =
                java.util.Set.of("approval.granted", "approval.rejected", "approval.invalid", "operator.command");

        @Option(names = "--run", required = true)
        String run;

        @Option(names = "--timeout", defaultValue = "PT2H", description = "ISO-8601 (default: ${DEFAULT-VALUE})")
        java.time.Duration timeout;

        @Option(names = "--poll", defaultValue = "PT10S")
        java.time.Duration poll;

        @Override
        public Integer call() throws InterruptedException {
            var log = new JdbcEventLog(DatabaseEnv.fromEnvironment());
            long after = log.read(run).stream().mapToLong(e -> e.seq()).max().orElse(0);
            Instant deadline = Instant.now().plus(timeout);
            while (Instant.now().isBefore(deadline)) {
                var decided = log.read(run).stream()
                        .filter(e -> e.seq() > after && DECISIONS.contains(e.type()))
                        .findFirst();
                if (decided.isPresent()) {
                    System.out.println(decided.get().type() + " by "
                            + decided.get().actor() + " at seq " + decided.get().seq());
                    return 0;
                }
                Thread.sleep(poll.toMillis());
            }
            System.out.println("no decision within " + timeout + "; continuing so the run can fold any expiry");
            return 0;
        }
    }

    static final Map<String, Class<?>> ALL =
            Map.of("stop", Stop.class, "resume", Resume.class, "resolve", Resolve.class, "status", Status.class);
}
