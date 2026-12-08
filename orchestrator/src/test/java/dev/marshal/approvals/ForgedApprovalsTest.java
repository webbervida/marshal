package dev.marshal.approvals;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.anchor.AnchorVerifier;
import dev.marshal.engine.Budget;
import dev.marshal.engine.Command;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.NodeStatus;
import dev.marshal.engine.RunState;
import dev.marshal.engine.RunStatus;
import dev.marshal.evidence.EvidenceDocument;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import dev.marshal.metrics.RunHistory;
import dev.marshal.run.ApprovalDesk;
import dev.marshal.run.EventCodec;
import dev.marshal.run.Orchestrator;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.store.VerifyReport;
import dev.marshal.testing.MutableClock;
import dev.marshal.util.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Attacks on approvals found by an adversarial review (2026-12-07), kept as regressions. Each test asserts the
 * attack now FAILS. Graph: A (agent) -> H (human gate); the run uses the legitimate trust set and profile NORMAL,
 * as RunCommand does in HUMAN mode. The attacks that need direct database writes are not stopped by the
 * orchestrator (see LIMITATIONS); the tests for them document today's behaviour.
 */
class ForgedApprovalsTest {

    @TempDir
    static Path keysDir;

    @TempDir
    Path work;

    static TrustFixture fx;

    static final GraphSpec GRAPH = new GraphSpec(
            "adv",
            List.of(
                    node("A", Stage.REQUIREMENTS, NodeKind.AGENT, "analyst", List.of()),
                    node("H", Stage.ARCHITECTURE_DESIGN, NodeKind.HUMAN, null, List.of("A"))),
            false);

    final MutableClock clock = new MutableClock(Instant.now().truncatedTo(ChronoUnit.SECONDS));
    final InMemoryEventLog log = new InMemoryEventLog(clock);
    final String run = "run-" + UUID.randomUUID();
    Approvals runApprovals;
    ApprovalDesk desk;
    ApprovalDesk.Bound bound;
    Path packet;

    static NodeSpec node(String id, Stage stage, NodeKind kind, String role, List<String> deps) {
        return new NodeSpec(
                id, stage, kind, role, deps, JoinPolicy.ALL_SUCCEED, 2, 0, null, Duration.ofMinutes(30), Set.of(), "");
    }

    @BeforeAll
    static void keys() throws Exception {
        fx = TrustFixture.create(keysDir);
    }

    @BeforeEach
    void runWaitingAtH() throws Exception {
        engine("orchestrator", new EngineEvent.RunStarted(GRAPH.hash(), Budget.unlimitedForTests()));
        engine("executor", new EngineEvent.NodeStarted("A", 1, dev.marshal.engine.Fallback.STANDARD));
        engine("executor", new EngineEvent.NodeSucceeded("A", 1, Map.of(), Set.of(), dev.marshal.engine.Usage.NONE));
        assertThat(state().node("H").status()).isEqualTo(NodeStatus.AWAITING_APPROVAL);
        packet = Files.createDirectories(work.resolve("packet"));
        Files.writeString(packet.resolve("spec.yaml"), "spec v1\n");
        runApprovals = new Approvals(log, fx.trust(), Profile.NORMAL, clock);
        desk = new ApprovalDesk(log, run, runApprovals, Optional.empty(), Duration.ofHours(1));
        bound = desk.open(
                new Command.RequestApproval(run, "H", 1, GRAPH.hash()), packet, List.of("spec.yaml"), GRAPH.hash());
    }

    void engine(String actor, EngineEvent e) {
        log.append(EventCodec.encode(run, actor, e));
    }

    RunState state() {
        return Orchestrator.rebuild(log, GRAPH, run);
    }

    /** What the running loop does each tick (LiveExecutor.poll -> desk.translate -> append). */
    List<EngineEvent> loopTick() {
        List<EngineEvent> out = desk.translate();
        out.forEach(e -> engine("orchestrator", e));
        return out;
    }

    ApprovalRequest pendingRequest() {
        return runApprovals.pending(run, bound.requestId()).orElseThrow();
    }

    ArtifactState current() {
        return desk.current(bound, pendingRequest());
    }

    String evidenceHtml() {
        RunHistory h = RunHistory.replay(run, GRAPH, log.read(run));
        return EvidenceDocument.render(List.of(h), Map.of(run, log.verify(run)), Instant.now());
    }

    Event lastOfType(String type) {
        return log.read(run).stream()
                .filter(e -> e.type().equals(type))
                .reduce((a, b) -> b)
                .orElseThrow();
    }

    /** F1: a caller brings their own allowed_signers and roles files. */
    @Test
    void aDecisionJudgedAgainstTheCallersOwnTrustSetIsIgnored() throws Exception {
        Path evil = Files.createDirectories(work.resolve("evil"));
        Path key = evil.resolve("boss_ed25519");
        SshKeys.generateEd25519(key, "x");
        String principal = "cto@bank.example";
        Path signers = Files.writeString(
                evil.resolve("allowed_signers"),
                SshKeys.allowedSignersLine(principal, SshKeys.publicKeyLine(key)) + "\n");
        Path roles = Files.writeString(evil.resolve("roles.json"), "{\"" + principal + "\":\"PLATFORM_APPROVER\"}");
        TrustSet rogue = TrustSet.load(signers, roles);
        // exactly DecisionCommand.call(): new Approvals(log, TrustSet.load(callerFiles), Profile.fromWire(--profile))
        Approvals attacker = new Approvals(log, rogue, Profile.NORMAL, clock);
        SubmitOutcome out = attacker.submit(
                run, new KeySigner(key, principal, clock).sign(pendingRequest(), Decision.APPROVE, "lgtm"), current());

        // The attacker's own process believes it; the run, judging against its own trust set, does not.
        assertThat(out).isInstanceOf(SubmitOutcome.Granted.class);
        assertThat(loopTick()).isEmpty();
        assertThat(state().node("H").status()).isEqualTo(NodeStatus.AWAITING_APPROVAL);
        assertThat(runApprovals.status(run, bound.requestId())).contains(ApprovalStatus.PENDING);
        // and a legitimate decision can still be made
        runApprovals.submit(
                run,
                fx.sign(
                        ApprovalPayload.forRequest(
                                pendingRequest(), Decision.APPROVE, "", TrustFixture.HUMAN, clock.instant()),
                        TrustFixture.HUMAN),
                current());
        assertThat(loopTick()).hasSize(1);
        assertThat(state().node("H").status()).isEqualTo(NodeStatus.SUCCEEDED);
    }

    /** F2: a CI key signs under a profile the caller chose (ci). */
    @Test
    void aCiKeyUnderASelfChosenProfileDoesNotPassAHumanGate() {
        Approvals ciCli = new Approvals(log, fx.trust(), Profile.CI, clock); // marshal approve --profile ci
        SubmitOutcome out = ciCli.submit(
                run,
                fx.sign(
                        ApprovalPayload.forRequest(
                                pendingRequest(), Decision.APPROVE, "", TrustFixture.CI, clock.instant()),
                        TrustFixture.CI),
                current());
        assertThat(out).isInstanceOf(SubmitOutcome.Granted.class);
        assertThat(loopTick()).isEmpty();
        assertThat(state().node("H").status()).isEqualTo(NodeStatus.AWAITING_APPROVAL);
    }

    /** F3a: an approval.granted event with no valid signature. */
    @Test
    void anUnsignedApprovalEventIsIgnored() {
        log.append(NewEvent.of(
                run,
                "human:will@bank.example",
                "approval.granted",
                Json.tree(Map.of(
                        "request_id", bound.requestId(),
                        "principal", "will@bank.example",
                        "role", "HUMAN",
                        "profile", "normal",
                        "releasable", true,
                        "signature", "not a signature"))));
        assertThat(loopTick()).isEmpty();
        assertThat(state().node("H").status()).isEqualTo(NodeStatus.AWAITING_APPROVAL);
        assertThat(runApprovals.status(run, bound.requestId())).contains(ApprovalStatus.PENDING);
    }

    /** F3b, OPEN (LIMITATIONS): a database writer can append engine.ApprovalGranted directly; only anchors detect it. */
    @Test
    void openADatabaseWriterCanAppendABareEngineApproval() {
        Orchestrator.submit(log, run, "human:will", new EngineEvent.ApprovalGranted("H", "made-up", "will"));
        assertThat(state().node("H").status()).isEqualTo(NodeStatus.SUCCEEDED);
        assertThat(log.read(run).stream().noneMatch(e -> e.type().equals("approval.granted")))
                .isTrue();
        assertThat(log.verify(run).ok()).isTrue();
    }

    /** F4, OPEN (LIMITATIONS): a database writer can append engine stop/resume events without a signed command. */
    @Test
    void openADatabaseWriterCanAppendUnsignedOperatorEvents() {
        Orchestrator.submit(log, run, "human:ceo", new EngineEvent.StopRequested("stop (by human:ceo)"));
        assertThat(state().status()).isEqualTo(RunStatus.STOPPED_SAFE);
        Orchestrator.submit(log, run, "human:ceo", new EngineEvent.ResumeRequested("human:ceo"));
        assertThat(state().status()).isNotEqualTo(RunStatus.STOPPED_SAFE);
        assertThat(log.read(run).stream().noneMatch(e -> e.type().equals("operator.command")))
                .isTrue();
    }

    /** F5: two processes decide at once; the evidence must show the first decision, which the engine acted on. */
    @Test
    void evidenceShowsTheDecisionTheEngineActedOn() {
        List<Event> snapshot = log.read(run); // process B reads PENDING before process A appends
        EventLog stale = new StaleReadLog(log, snapshot);
        Approvals procA = new Approvals(log, fx.trust(), Profile.NORMAL, clock);
        Approvals procB = new Approvals(stale, fx.trust(), Profile.NORMAL, clock);
        ApprovalRequest req = pendingRequest();
        ArtifactState cur = current();
        assertThat(procA.submit(
                        run,
                        fx.sign(
                                ApprovalPayload.forRequest(
                                        req, Decision.REJECT, "unsafe migration", TrustFixture.HUMAN, clock.instant()),
                                TrustFixture.HUMAN),
                        cur))
                .isInstanceOf(SubmitOutcome.Rejected.class);
        assertThat(procB.submit(
                        run,
                        fx.sign(
                                ApprovalPayload.forRequest(
                                        req, Decision.APPROVE, "", TrustFixture.PLATFORM, clock.instant()),
                                TrustFixture.PLATFORM),
                        cur))
                .isInstanceOf(SubmitOutcome.Granted.class);
        assertThat(runApprovals.status(run, req.requestId())).contains(ApprovalStatus.REJECTED);
        assertThat(loopTick()).singleElement().isInstanceOf(EngineEvent.ApprovalRejected.class);
        String html = evidenceHtml();
        int row = html.indexOf(req.requestId().substring(0, 20));
        String tail = html.substring(row, html.indexOf("</tr>", row));
        assertThat(tail).contains("rejected").doesNotContain(">granted<");
    }

    /** F6: a key registered as *@marshal.invalid would sign as any principal. */
    @Test
    void wildcardPrincipalsAreRefused() throws Exception {
        Path dir = Files.createDirectories(work.resolve("wild"));
        String ciPub = SshKeys.publicKeyLine(fx.key(TrustFixture.CI));
        Path signers = Files.writeString(
                dir.resolve("allowed_signers"),
                "*@marshal.invalid namespaces=\"marshal-approval,marshal-operator\" " + ciPub + "\n");
        Path roles = Files.writeString(
                dir.resolve("roles.json"),
                "{\"ci@marshal.invalid\":\"CI_SCRIPTED_NOT_HUMAN\",\"release-lead@marshal.invalid\":\"HUMAN\"}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> TrustSet.load(signers, roles))
                .hasMessageContaining("patterns are not accepted");
    }

    /** F7, OPEN (LIMITATIONS): a change to the exported packet after a grant voids nothing. */
    @Test
    void openAPostGrantPacketChangeIsNotVoided() throws Exception {
        runApprovals.submit(
                run,
                fx.sign(
                        ApprovalPayload.forRequest(
                                pendingRequest(), Decision.APPROVE, "", TrustFixture.HUMAN, clock.instant()),
                        TrustFixture.HUMAN),
                current());
        loopTick();
        Files.writeString(packet.resolve("spec.yaml"), "spec v2 - something else entirely\n");
        loopTick();
        assertThat(log.read(run).stream().noneMatch(e -> e.type().equals("approval.voided")))
                .isTrue();
        assertThat(runApprovals.status(run, bound.requestId())).contains(ApprovalStatus.GRANTED);
        assertThat(state().node("H").status()).isEqualTo(NodeStatus.SUCCEEDED);
    }

    /** F8: with no authenticated anchor, verify --anchors must not say OK. */
    @Test
    void noAuthenticatedAnchorIsNotOk() {
        var report = new AnchorVerifier(log, List.of()).verify(run);
        assertThat(report.ok()).isFalse();
        assertThat(report.verdict().name()).isEqualTo("NOT_ANCHORED");
    }

    /** HELD: a grant that arrives after a safe stop does not pass the gate, and after resume a new request is needed. */
    @Test
    void heldGrantAfterStopDoesNotCount() {
        ApprovalRequest req = pendingRequest();
        Orchestrator.submit(log, run, "human:x", new EngineEvent.StopRequested("stop"));
        runApprovals.submit(
                run,
                fx.sign(
                        ApprovalPayload.forRequest(req, Decision.APPROVE, "", TrustFixture.HUMAN, clock.instant()),
                        TrustFixture.HUMAN),
                current());
        loopTick();
        assertThat(state().node("H").status()).isEqualTo(NodeStatus.STOPPED_SAFE);
        Orchestrator.submit(log, run, "human:x", new EngineEvent.ResumeRequested("human:x"));
        assertThat(state().node("H").status()).isEqualTo(NodeStatus.AWAITING_APPROVAL);
        assertThat(state().node("H").attempt()).isEqualTo(2);
    }

    /** HELD: principal case / cross-run replay. */
    @Test
    void heldCaseAndCrossRun() {
        ApprovalRequest req = pendingRequest();
        SubmitOutcome upper = runApprovals.submit(
                run,
                fx.sign(
                        ApprovalPayload.forRequest(req, Decision.APPROVE, "", "Alice@example.test", clock.instant()),
                        TrustFixture.HUMAN),
                current());
        assertThat(((SubmitOutcome.Invalid) upper).reason()).isEqualTo(InvalidReason.UNKNOWN_PRINCIPAL);
        SignedApproval good = fx.sign(
                ApprovalPayload.forRequest(req, Decision.APPROVE, "", TrustFixture.HUMAN, clock.instant()),
                TrustFixture.HUMAN);
        SubmitOutcome other = runApprovals.submit("other-run", good, current());
        assertThat(((SubmitOutcome.Invalid) other).reason()).isEqualTo(InvalidReason.RUN_MISMATCH);
    }

    /** Delegates writes; reads return a fixed snapshot (a second process that read before the first appended). */
    record StaleReadLog(EventLog real, List<Event> snapshot) implements EventLog {
        public Event append(NewEvent e) {
            return real.append(e);
        }

        public List<Event> read(String r) {
            return snapshot;
        }

        public List<Event> readAfter(String r, long s) {
            return snapshot.stream().filter(e -> e.seq() > s).toList();
        }

        public List<String> runs() {
            return real.runs();
        }

        public Optional<Event> head(String r) {
            return real.head(r);
        }

        public VerifyReport verify(String r) {
            return real.verify(r);
        }

        public String putBlob(byte[] b) {
            return real.putBlob(b);
        }

        public Optional<byte[]> getBlob(String s) {
            return real.getBlob(s);
        }
    }
}
