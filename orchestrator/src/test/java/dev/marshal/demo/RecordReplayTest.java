package dev.marshal.demo;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.approvals.Approvals;
import dev.marshal.approvals.Decision;
import dev.marshal.approvals.DemoKeys;
import dev.marshal.approvals.KeySigner;
import dev.marshal.approvals.Profile;
import dev.marshal.approvals.ScriptedApprover;
import dev.marshal.approvals.SubmitOutcome;
import dev.marshal.approvals.TrustSet;
import dev.marshal.engine.Budget;
import dev.marshal.engine.Command;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.RunState;
import dev.marshal.engine.RunStatus;
import dev.marshal.engine.Usage;
import dev.marshal.graph.GraphLoader;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import dev.marshal.run.ApprovalDesk;
import dev.marshal.run.NodeExecutor;
import dev.marshal.run.Orchestrator;
import dev.marshal.store.InMemoryEventLog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecordReplayTest {

    static final GraphSpec SDLC = GraphLoader.load(Path.of("../graph/sdlc.v1.yaml"));
    static final Budget BUDGET = new Budget(Long.MAX_VALUE, 1e9, Long.MAX_VALUE, 20);

    /** A stand-in "live" executor: every node succeeds; approvals go through the real desk with packets on disk. */
    static final class Recorded implements NodeExecutor {
        final ApprovalDesk desk;
        final Path runDir;

        Recorded(ApprovalDesk desk, Path runDir) {
            this.desk = desk;
            this.runDir = runDir;
        }

        @Override
        public EngineEvent start(Command.StartNode c) {
            Set<String> skip = c.node().equals("R2") ? Set.of("H1") : Set.of();
            return new EngineEvent.NodeSucceeded(
                    c.node(), c.attempt(), Map.of("out", c.node()), skip, new Usage(100, 0.01, 1));
        }

        @Override
        public EngineEvent compensate(Command.Compensate c) {
            return new EngineEvent.CompensationDone(c.node(), c.attempt());
        }

        @Override
        public void cancel(Command.CancelNode c) {}

        @Override
        public void requestApproval(Command.RequestApproval c) {
            try {
                Path dir = runDir.resolve("approval").resolve(c.node() + "-" + c.attempt());
                Files.createDirectories(dir);
                Files.writeString(dir.resolve("packet.txt"), "artifacts for " + c.node());
                desk.open(c, dir, List.of("packet.txt"), c.graphHash());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        @Override
        public void escalate(Command.Escalate c) {}

        @Override
        public List<EngineEvent> poll(RunState state) {
            return desk.translate();
        }

        @Override
        public List<EngineEvent> afterSuccess(EngineEvent.NodeSucceeded e, RunState state) {
            if (!e.node().equals("D2")) {
                return List.of();
            }
            List<NodeSpec> tasks = List.of(new NodeSpec(
                    "I1",
                    Stage.IMPLEMENTATION,
                    NodeKind.AGENT,
                    "implementer",
                    List.of(),
                    JoinPolicy.ALL_SUCCEED,
                    3,
                    0,
                    null,
                    Duration.ofMinutes(5),
                    Set.of("REQ-001"),
                    "task"));
            return List.of(new EngineEvent.TasksSpliced(
                    "IMPL", tasks, state.previewSplice("IMPL", tasks).hash()));
        }
    }

    static boolean sshKeygen() {
        try {
            return new ProcessBuilder("ssh-keygen", "-?").start().waitFor() >= 0;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void recordedRunReplaysWithLiveSignaturesAndRejectionTakesNoInventedPath(@TempDir Path tmp) throws Exception {
        Assumptions.assumeTrue(sshKeygen(), "ssh-keygen not available");
        DemoKeys keys = DemoKeys.createIn(Files.createDirectories(tmp.resolve("keys")));
        TrustSet trust = TrustSet.load(keys.allowedSigners(), keys.roles());

        // 1. Record: a run approved by the scripted CI approver (real signatures, profile ci).
        var liveLog = new InMemoryEventLog();
        Approvals ci = new Approvals(liveLog, trust, Profile.fromWire("ci"), Clock.systemUTC());
        var liveDesk = new ApprovalDesk(
                liveLog,
                "rec-1",
                ci,
                Optional.of(new ScriptedApprover(ci, keys.ciKey(), Clock.systemUTC())),
                Duration.ofHours(1));
        Path runDir = tmp.resolve("runs/rec-1");
        RunState live = new Orchestrator(liveLog, SDLC, new Recorded(liveDesk, runDir), "rec-1").run(BUDGET);
        assertThat(live.status()).isEqualTo(RunStatus.SUCCEEDED);

        // 2. Export.
        Path out = tmp.resolve("recording");
        Recording.export(liveLog, "rec-1", runDir, out);
        Recording rec = Recording.load(out);
        assertThat(rec.events()).hasSize(liveLog.read("rec-1").size());

        // 3. Replay with a person (demo key) approving: same end state, replayed evidence marked as such.
        var demoLog = new InMemoryEventLog();
        Approvals demo = new Approvals(demoLog, trust, Profile.fromWire("demo"), Clock.systemUTC());
        var demoDesk = new ApprovalDesk(demoLog, "demo-1", demo, Optional.empty(), Duration.ofHours(1));
        var replay = new ReplayExecutor(rec, demoLog, "demo-1", demoDesk, 1e9, s -> {});
        var signer = new KeySigner(keys.demoKey(), DemoKeys.DEMO_PRINCIPAL, Clock.systemUTC());
        RunState s = null;
        for (int i = 0; i < 5; i++) {
            s = new Orchestrator(demoLog, SDLC, replay, "demo-1").run(BUDGET);
            if (s.status() != RunStatus.AWAITING_HUMAN) {
                break;
            }
            var b = demoDesk.pending().get(0);
            var req = demo.pending("demo-1", b.requestId()).orElseThrow();
            SubmitOutcome o = demo.submit("demo-1", signer.sign(req, Decision.APPROVE, "ok"), demoDesk.current(b, req));
            assertThat(o).isInstanceOf(SubmitOutcome.Granted.class);
            assertThat(((SubmitOutcome.Granted) o).releasable()).isFalse(); // demo approvals never make a release
        }
        assertThat(s.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(s.nodes().keySet()).isEqualTo(live.nodes().keySet());
        assertThat(demoLog.verify("demo-1").ok()).isTrue();

        // 4. Replay again, but reject the spec at H2: rework needs D1#2, which was never recorded -> fails, not
        // invented.
        var log3 = new InMemoryEventLog();
        Approvals demo3 = new Approvals(log3, trust, Profile.fromWire("demo"), Clock.systemUTC());
        var desk3 = new ApprovalDesk(log3, "demo-2", demo3, Optional.empty(), Duration.ofHours(1));
        var replay3 = new ReplayExecutor(rec, log3, "demo-2", desk3, 1e9, x -> {});
        RunState r = new Orchestrator(log3, SDLC, replay3, "demo-2").run(BUDGET);
        assertThat(r.status()).isEqualTo(RunStatus.AWAITING_HUMAN);
        var b = desk3.pending().get(0);
        assertThat(b.node()).isEqualTo("H2");
        var req = demo3.pending("demo-2", b.requestId()).orElseThrow();
        demo3.submit("demo-2", signer.sign(req, Decision.REJECT, "use a bounded queue"), desk3.current(b, req));
        r = new Orchestrator(log3, SDLC, replay3, "demo-2").run(BUDGET);
        assertThat(r.node("D1").attempt()).isEqualTo(2);
        assertThat(r.node("D1").status().name()).isEqualTo("ESCALATED");
    }

    @Test
    void scriptedCiRejectionReworksTheDesignOnceAndIsLabelledNotHuman(@TempDir Path tmp) throws Exception {
        Assumptions.assumeTrue(sshKeygen(), "ssh-keygen not available");
        DemoKeys keys = DemoKeys.createIn(Files.createDirectories(tmp.resolve("keys")));
        TrustSet trust = TrustSet.load(keys.allowedSigners(), keys.roles());
        var log = new InMemoryEventLog();
        Approvals ci = new Approvals(log, trust, Profile.fromWire("ci"), Clock.systemUTC());
        var desk = new ApprovalDesk(
                log,
                "rej-1",
                ci,
                Optional.of(new ScriptedApprover(
                        ci,
                        keys.ciKey(),
                        Clock.systemUTC(),
                        java.util.Map.of("H2", "store campaigns in their own table"))),
                Duration.ofHours(1));
        RunState s = new Orchestrator(log, SDLC, new Recorded(desk, tmp.resolve("runs/rej-1")), "rej-1").run(BUDGET);

        assertThat(s.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(s.node("D1").attempt()).isEqualTo(2);
        var rejected = log.read("rej-1").stream()
                .filter(e -> e.type().equals("approval.rejected"))
                .toList();
        assertThat(rejected).hasSize(1);
        assertThat(rejected.get(0).payload().path("signed_payload").toString())
                .contains("scripted CI rejection (NOT HUMAN): store campaigns in their own table");
        assertThat(rejected.get(0).payload().path("principal").asText()).isEqualTo(DemoKeys.CI_PRINCIPAL);
        // The reason reaches the reworked node as feedback, not just "rejected".
        assertThat(log.read("rej-1").stream()
                        .filter(e -> e.type().equals("cmd.StartNode"))
                        .map(e -> e.payload().path("command"))
                        .filter(cmd -> cmd.path("node").asText().equals("D1")
                                && cmd.path("attempt").asInt() == 2))
                .singleElement()
                .satisfies(cmd ->
                        assertThat(cmd.path("feedback").asText()).contains("store campaigns in their own table"));
    }

    @Test
    void aDecisionReservedForAPersonIsNotScriptedAndExpiresIntoASafeStop(@TempDir Path tmp) throws Exception {
        Assumptions.assumeTrue(sshKeygen(), "ssh-keygen not available");
        DemoKeys keys = DemoKeys.createIn(Files.createDirectories(tmp.resolve("keys")));
        TrustSet trust = TrustSet.load(keys.allowedSigners(), keys.roles());
        var log = new InMemoryEventLog();
        Approvals ci = new Approvals(log, trust, Profile.fromWire("ci"), Clock.systemUTC());
        var desk = new ApprovalDesk(
                log,
                "dor-1",
                ci,
                Optional.of(new ScriptedApprover(ci, keys.ciKey(), Clock.systemUTC(), java.util.Map.of())),
                Duration.ofSeconds(2));
        desk.reserveForPerson(node -> node.equals("H2"));
        var exec = new Recorded(desk, tmp.resolve("runs/dor-1"));

        RunState waiting = new Orchestrator(log, SDLC, exec, "dor-1").run(BUDGET);
        assertThat(waiting.status()).isEqualTo(RunStatus.AWAITING_HUMAN);
        assertThat(waiting.node("H2").status().name()).isEqualTo("AWAITING_APPROVAL");
        assertThat(log.read("dor-1").stream().filter(e -> e.type().equals("approval.scripted_abstained")))
                .singleElement()
                .satisfies(e -> assertThat(e.payload().path("reason").asText()).contains("NOT HUMAN, abstains"));
        assertThat(log.read("dor-1").stream()
                        .filter(e -> e.type().equals("approval.granted") && "H2".equals(e.nodeId())))
                .isEmpty();

        Thread.sleep(2500); // nobody answers; a restart after the deadline folds in the expiry
        RunState stopped = new Orchestrator(log, SDLC, exec, "dor-1").run(BUDGET);
        assertThat(stopped.status()).isEqualTo(RunStatus.STOPPED_SAFE);
        assertThat(log.read("dor-1").stream().filter(e -> e.type().equals("approval.scripted_abstained")))
                .hasSize(1);
        var events = log.read("dor-1");
        long expiredAt = events.stream()
                .filter(e -> e.type().equals("engine.ApprovalExpired"))
                .findFirst()
                .orElseThrow()
                .seq();
        assertThat(events.stream().filter(e -> e.seq() > expiredAt && e.type().equals("cmd.RequestApproval")))
                .as("an expired request is not re-issued on the way to the safe stop")
                .isEmpty();
    }
}
