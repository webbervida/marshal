package dev.marshal.approvals;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.engine.Budget;
import dev.marshal.engine.Command;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.NodeStatus;
import dev.marshal.engine.RunState;
import dev.marshal.engine.RunStatus;
import dev.marshal.engine.Scheduler;
import dev.marshal.engine.Usage;
import dev.marshal.gateway.PolicyBundle;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import dev.marshal.run.ApprovalDesk;
import dev.marshal.store.EventLog;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.testing.MutableClock;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A human node re-requested after stop/resume (or a re-plan / rework) gets a NEW request. Found by an adversarial
 * review (2026-12-07): the old request stayed open, and a signature on it passed the new attempt, whose artifacts
 * the signer never saw. Now the old request is voided when the new one opens, and only the current request can
 * decide or expire the node.
 */
class SupersededRequestTest {

    @TempDir
    static Path keysDir;

    @TempDir
    Path work;

    static TrustFixture fx;

    @BeforeAll
    static void keys() throws IOException {
        fx = TrustFixture.create(keysDir);
    }

    static NodeSpec spec(String id, NodeKind kind, String... deps) {
        return new NodeSpec(
                id,
                Stage.IMPLEMENTATION,
                kind,
                "x",
                List.of(deps),
                JoinPolicy.ALL_SUCCEED,
                3,
                0,
                null,
                Duration.ofMinutes(5),
                Set.of(),
                id);
    }

    final MutableClock clock = new MutableClock(Instant.now().truncatedTo(ChronoUnit.SECONDS));
    final EventLog log = new InMemoryEventLog(clock);
    final String run = "adv-run";
    final GraphSpec g = new GraphSpec(
            "tiny",
            List.of(spec("A", NodeKind.AGENT), spec("H", NodeKind.HUMAN, "A"), spec("B", NodeKind.AGENT, "H")),
            false);
    RunState s;
    List<Command> last;

    void apply(EngineEvent e) {
        Scheduler.Step st = Scheduler.step(s, e);
        s = st.state();
        last = st.commands();
    }

    Command.RequestApproval req() {
        return last.stream()
                .filter(c -> c instanceof Command.RequestApproval)
                .map(c -> (Command.RequestApproval) c)
                .findFirst()
                .orElseThrow();
    }

    ApprovalDesk.Bound open(ApprovalDesk desk, Command.RequestApproval c, String content) throws IOException {
        Path dir = work.resolve("H-" + c.attempt());
        Files.createDirectories(dir.resolve("plan"));
        Files.writeString(dir.resolve("plan/tasks.yaml"), content);
        return desk.open(c, dir, List.of("plan/tasks.yaml"), c.graphHash());
    }

    void setUp(ApprovalDesk[] deskOut, ApprovalDesk.Bound[] bounds) throws IOException {
        Approvals approvals = new Approvals(log, fx.trust(), Profile.NORMAL, clock);
        ApprovalDesk desk = new ApprovalDesk(log, run, approvals, Optional.empty(), Duration.ofHours(1));
        s = RunState.create(run, g);
        apply(new EngineEvent.RunStarted(g.hash(), new Budget(1_000_000, 10, 3600, 10)));
        apply(new EngineEvent.NodeSucceeded("A", 1, Map.of(), Set.of(), Usage.NONE));
        bounds[0] = open(desk, req(), "tasks: v1 (what the human reviewed)");
        clock.advance(Duration.ofMinutes(50));
        apply(new EngineEvent.StopRequested("operator stop"));
        apply(new EngineEvent.ResumeRequested("human:op"));
        bounds[1] = open(desk, req(), "tasks: v2 (different content, nobody has looked at it)");
        deskOut[0] = desk;
    }

    @Test
    void theOldRequestIsVoidedAndOnlyTheCurrentOneDecides() throws IOException {
        ApprovalDesk[] d = new ApprovalDesk[1];
        ApprovalDesk.Bound[] b = new ApprovalDesk.Bound[2];
        setUp(d, b);
        Approvals approvals = d[0].approvals();
        assertThat(approvals.status(run, b[0].requestId())).contains(ApprovalStatus.VOIDED);
        assertThat(approvals.pending(run, b[0].requestId())).isEmpty(); // `marshal approve` refuses: not pending
        // even a decision already recorded on the old request before it was voided never reaches the engine
        assertThat(d[0].translate()).isEmpty();
        assertThat(s.node("H").status()).isEqualTo(NodeStatus.AWAITING_APPROVAL);
        // the current request decides the node
        ApprovalRequest current = approvals.pending(run, b[1].requestId()).orElseThrow();
        ArtifactState state =
                ArtifactState.fromWorkspace(b[1].dir(), current.digests().keySet(), PolicyBundle.hash(), g.hash());
        assertThat(approvals.submit(
                        run,
                        fx.sign(
                                ApprovalPayload.forRequest(
                                        current, Decision.APPROVE, "", TrustFixture.HUMAN, clock.instant()),
                                TrustFixture.HUMAN),
                        state))
                .isInstanceOf(SubmitOutcome.Granted.class);
        d[0].translate().forEach(this::apply);
        assertThat(s.node("H").status()).isEqualTo(NodeStatus.SUCCEEDED);
    }

    @Test
    void expiryOfTheOldRequestDoesNotStopTheRun() throws IOException {
        ApprovalDesk[] d = new ApprovalDesk[1];
        ApprovalDesk.Bound[] b = new ApprovalDesk.Bound[2];
        setUp(d, b);
        clock.advance(Duration.ofMinutes(15)); // old request (t0+60m) expired, new (t0+110m) still pending
        d[0].translate().forEach(this::apply);
        assertThat(s.status()).isNotEqualTo(RunStatus.STOPPED_SAFE);
        assertThat(s.node("H").status()).isEqualTo(NodeStatus.AWAITING_APPROVAL);
        assertThat(d[0].approvals().status(run, b[1].requestId())).contains(ApprovalStatus.PENDING);
    }
}
