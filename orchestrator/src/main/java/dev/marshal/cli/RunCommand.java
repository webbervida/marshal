package dev.marshal.cli;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.agents.AgentRunner;
import dev.marshal.engine.Budget;
import dev.marshal.engine.RunState;
import dev.marshal.graph.GraphLoader;
import dev.marshal.graph.GraphSpec;
import dev.marshal.host.DatabaseEnv;
import dev.marshal.run.Gates;
import dev.marshal.run.LiveExecutor;
import dev.marshal.run.Orchestrator;
import dev.marshal.run.TicketBoard;
import dev.marshal.run.Workspace;
import dev.marshal.sandbox.DockerSandbox;
import dev.marshal.sandbox.SandboxManager;
import dev.marshal.store.JdbcEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.store.Schema;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** Start or resume a live run. Re-running the same command after a crash or an approval resumes from the log. */
@Command(name = "run", description = "Start or resume a run of the SDLC graph for a ticket.")
final class RunCommand implements Callable<Integer> {

    @Option(names = "--run-id", required = true, description = "run id ([A-Za-z0-9._-])")
    String runId;

    @Option(names = "--ticket", required = true, description = "ticket YAML file")
    Path ticket;

    @Option(names = "--holdout", required = true, description = "orchestrator-owned holdout test directory")
    Path holdout;

    @Option(names = "--root", defaultValue = ".", description = "Marshal repo root (prompts/, graph/, app-scaffold/)")
    Path root;

    @Option(names = "--approvals", defaultValue = "HUMAN", description = "HUMAN or CI_SCRIPTED (labelled NOT HUMAN)")
    LiveExecutor.ApprovalMode approvals;

    @Option(names = "--image", defaultValue = "marshal-sandbox:latest", description = "sandbox image")
    String image;

    @Option(names = "--agent-timeout", defaultValue = "PT45M", description = "per-attempt agent timeout (ISO-8601)")
    Duration agentTimeout;

    @Option(names = "--graph", defaultValue = "graph/sdlc.v3.yaml", description = "graph YAML, relative to --root")
    String graphFile;

    @Option(
            names = "--contract-from",
            description = "baseline: reuse the frozen contract (and lock) of this Marshal run")
    String contractFrom;

    @Option(
            names = "--ci-reject",
            description =
                    "CI only: NODE=reason rejects that node's first approval request (scripted, labelled NOT HUMAN)")
    java.util.Map<String, String> ciReject = new java.util.LinkedHashMap<>();

    @Option(names = "--base", description = "brownfield: golden base bundle to start from (see `marshal golden`)")
    Path base;

    @Option(
            names = "--approval-ttl",
            defaultValue = "P3D",
            description = "how long an approval request waits before it expires into a safe stop (ISO-8601)")
    Duration approvalTtl;

    @Option(names = "--max-usd", defaultValue = "150", description = "list-price-equivalent budget (BUD-01)")
    double maxUsd;

    @Override
    public Integer call() throws Exception {
        if (!runId.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("run id must match [A-Za-z0-9._-]{1,64}");
        }
        Path rootAbs = root.toAbsolutePath().normalize();
        Path runDir = rootAbs.resolve("runs").resolve(runId);
        Files.createDirectories(runDir);
        var db = DatabaseEnv.fromEnvironment();
        try (var c = db.open()) {
            Schema.migrate(c);
        }
        lease = holdRunLease(db, runId);
        var log = new JdbcEventLog(db);
        GraphSpec graph = GraphLoader.load(rootAbs.resolve(resolveGraphFile(log)));

        // Pin the gateway build this run uses: agents launch the copy, never a jar that may be rebuilt mid-run.
        Path self = Path.of(RunCommand.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        Path pinned = runDir.resolve("marshal.jar");
        if (!Files.exists(pinned)) {
            Files.copy(self, pinned, StandardCopyOption.REPLACE_EXISTING);
        }
        boolean fresh = log.read(runId).isEmpty();
        var sandboxes = new SandboxManager(image);
        var ws = new Workspace(
                sandboxes, runId, runDir, rootAbs.resolve("app-scaffold"), base == null ? null : base.toAbsolutePath());
        JsonNode t = dev.marshal.run.LiveExecutorAccess.yaml(Files.readString(ticket));
        var board = new TicketBoard(t.path("key").asText("TICKET"), runId, runDir, log, Clock.systemUTC());
        var cfg = new LiveExecutor.Config(
                rootAbs, runDir, runId, ticket.toAbsolutePath(), holdout.toAbsolutePath(), approvals, agentTimeout);
        var gates = new Gates(cfg, ws, sandboxes, log);
        dev.marshal.approvals.Approvals approvals;
        Path ciKey = null;
        if (this.approvals == LiveExecutor.ApprovalMode.CI_SCRIPTED) {
            Path keys = runDir.resolve("ci-keys");
            if (!Files.exists(keys.resolve("ci_ed25519"))) {
                Files.createDirectories(keys);
                dev.marshal.approvals.DemoKeys.createIn(keys);
            }
            var k = new dev.marshal.approvals.DemoKeys(
                    keys,
                    keys.resolve("demo_ed25519"),
                    keys.resolve("ci_ed25519"),
                    keys.resolve("allowed_signers"),
                    keys.resolve("roles.json"));
            approvals = new dev.marshal.approvals.Approvals(
                    log,
                    dev.marshal.approvals.TrustSet.load(k.allowedSigners(), k.roles()),
                    dev.marshal.approvals.Profile.fromWire("ci"),
                    Clock.systemUTC());
            ciKey = k.ciKey();
        } else {
            approvals = new dev.marshal.approvals.Approvals(
                    log,
                    dev.marshal.approvals.TrustSet.load(
                            Path.of(System.getenv("MARSHAL_ALLOWED_SIGNERS")), Path.of(System.getenv("MARSHAL_ROLES"))),
                    humanModeProfile(),
                    Clock.systemUTC());
        }
        if (fresh) {
            Map<String, Object> config = config(rootAbs, graph, pinned);
            dev.marshal.approvals.RunTrust.record(config, approvals.trust(), approvals.profile());
            log.append(NewEvent.of(runId, "orchestrator", "run.config", Json.tree(config)));
        } else {
            // A resumed run judges decisions only against the trust set and profile it started with.
            dev.marshal.approvals.RunTrust.requireSame(log, runId, approvals.trust(), approvals.profile(), true);
        }
        var scripted = ciKey == null
                ? java.util.Optional.<dev.marshal.approvals.ScriptedApprover>empty()
                : java.util.Optional.of(
                        new dev.marshal.approvals.ScriptedApprover(approvals, ciKey, Clock.systemUTC(), ciReject));
        var desk = new dev.marshal.run.ApprovalDesk(log, runId, approvals, scripted, approvalTtl);
        var exec = new LiveExecutor(cfg, log, ws, new AgentRunner(pinned, "claude"), gates, board, desk);
        desk.reserveForPerson(node -> node.equals("H1") && exec.h1ReservedForPerson());
        if (contractFrom != null) {
            exec.baselineMode();
            installContract(rootAbs, runDir, ws);
        }
        RunState end = new Orchestrator(log, graph, exec, runId).run(new Budget(80_000_000, maxUsd, 8 * 3600, 25));
        System.out.println(
                "run " + runId + ": " + end.status() + (end.reason() == null ? "" : " (" + end.reason() + ")"));
        end.nodes().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> System.out.println("  " + e.getKey() + " "
                        + e.getValue().status() + " attempts=" + e.getValue().attempt()));
        return 0;
    }

    /**
     * A resumed run must use the graph it started with: the recorded graph file (or name), checked against the
     * hash in RunStarted. A different graph would fold the log into a different state, so refuse instead.
     */
    private String resolveGraphFile(JdbcEventLog log) {
        var events = log.read(runId);
        var config = events.stream().filter(e -> e.type().equals("run.config")).findFirst();
        if (config.isEmpty()) {
            return graphFile; // new run
        }
        String recorded = config.get().payload().path("graph_file").asText(null);
        String file = recorded != null
                ? recorded
                : "graph/" + config.get().payload().path("graph").asText() + ".yaml";
        String started = events.stream()
                .filter(e -> e.type().equals("engine.RunStarted"))
                .findFirst()
                .map(e -> e.payload().path("graphHash").asText())
                .orElse(null);
        String actual = GraphLoader.load(root.toAbsolutePath().normalize().resolve(file))
                .hash();
        if (started != null && !started.equals(actual)) {
            throw new IllegalStateException("run " + runId + " started on graph hash " + started + " but " + file
                    + " hashes to " + actual + "; refusing to resume on a different graph");
        }
        return file;
    }

    /** Held for the life of this process: the lease below is released when its session ends. */
    private java.sql.Connection lease;

    /**
     * One orchestrator process per run. A Postgres session-level advisory lock on the run id is taken before
     * anything is read or written, and held until the process exits (the database releases it if the process dies).
     * A second {@code marshal run} on the same run is refused instead of executing every effect a second time.
     */
    static java.sql.Connection holdRunLease(dev.marshal.store.ConnectionFactory db, String runId)
            throws java.sql.SQLException {
        java.sql.Connection c = db.open();
        try (var ps = c.prepareStatement("select pg_try_advisory_lock(hashtextextended('marshal-run:' || ?, 0))")) {
            ps.setString(1, runId);
            try (var rs = ps.executeQuery()) {
                rs.next();
                if (!rs.getBoolean(1)) {
                    c.close();
                    throw new IllegalStateException(
                            "run " + runId + " is being driven by another marshal process; refusing to drive it twice");
                }
            }
        }
        return c;
    }

    /** HUMAN mode never admits a scripted key: the profile is normal, or demo when asked for explicitly. */
    private static dev.marshal.approvals.Profile humanModeProfile() {
        var p = dev.marshal.approvals.Profile.fromWire(System.getenv().getOrDefault("MARSHAL_PROFILE", "normal"));
        if (p == dev.marshal.approvals.Profile.CI) {
            throw new IllegalArgumentException("MARSHAL_PROFILE=ci is only for --approvals CI_SCRIPTED");
        }
        return p;
    }

    /** Baseline: put the source run's frozen contract into the fresh workspace and copy its lock. */
    private void installContract(Path rootAbs, Path runDir, Workspace ws) throws Exception {
        if (Files.exists(runDir.resolve("contract.lock.json"))) {
            return; // already installed (resume)
        }
        Path src = rootAbs.resolve("runs").resolve(contractFrom);
        // The source run's CURRENT contract (including signed amendments), from its durable workspace bundle.
        Path tmp = Files.createTempDirectory("marshal-contract-");
        hostGit(
                tmp,
                "clone",
                "-q",
                src.resolve("workspace.bundle").toString(),
                tmp.resolve("ws").toString());
        Path ws0 = tmp.resolve("ws");
        var main = ws.main();
        Path contractRoot = ws0.resolve("src/test/java/app/shortlink/contract");
        try (var files = Files.walk(contractRoot)) {
            for (Path f : files.filter(Files::isRegularFile).toList()) {
                ws.writeFile(main, ws0.relativize(f).toString(), Files.readString(f));
            }
        }
        ws.commitOrchestrator("frozen contract from run " + contractFrom);
        Files.copy(src.resolve("contract.lock.json"), runDir.resolve("contract.lock.json"));
    }

    private static void hostGit(Path dir, String... args) {
        java.util.List<String> cmd =
                new java.util.ArrayList<>(List.of("git", "-C", dir.toString(), "-c", "core.hooksPath=/dev/null"));
        cmd.addAll(List.of(args));
        var r = DockerSandbox.run(cmd, new byte[0], Duration.ofMinutes(2));
        if (!r.ok()) {
            throw new IllegalStateException("git " + String.join(" ", args) + ": " + r.stderr());
        }
    }

    private Map<String, Object> config(Path rootAbs, GraphSpec graph, Path jar) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ticket", ticket.toString());
        m.put("ticket_sha256", Hashing.sha256(Files.readAllBytes(ticket)));
        m.put("graph", graph.name());
        m.put("graph_file", graphFile);
        m.put("graph_hash", graph.hash());
        m.put("approvals", approvals.name());
        m.put("image", image);
        m.put(
                "image_id",
                DockerSandbox.run(
                                List.of("docker", "image", "inspect", "-f", "{{.Id}}", image),
                                new byte[0],
                                Duration.ofSeconds(30))
                        .stdout()
                        .strip());
        m.put(
                "claude_code_version",
                DockerSandbox.run(List.of("claude", "--version"), new byte[0], Duration.ofSeconds(30))
                        .stdout()
                        .strip());
        m.put("gateway_jar_sha256", Hashing.sha256(Files.readAllBytes(jar)));
        Map<String, String> prompts = new LinkedHashMap<>();
        try (var s = Files.list(rootAbs.resolve("prompts"))) {
            s.sorted().forEach(p -> {
                try {
                    prompts.put(p.getFileName().toString(), Hashing.sha256(Files.readAllBytes(p)));
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
        }
        m.put("prompt_hashes", prompts);
        // Commit to the holdout's exact contents without revealing them in the log.
        StringBuilder hold = new StringBuilder();
        try (var s = Files.walk(holdout)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                hold.append(holdout.relativize(p))
                        .append(' ')
                        .append(Hashing.sha256(Files.readAllBytes(p)))
                        .append('\n');
            }
        }
        m.put("holdout_sha256", Hashing.sha256(hold.toString()));
        return m;
    }
}
