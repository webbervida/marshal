package dev.marshal.engine;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.engine.Command.StartNode;
import dev.marshal.engine.EngineEvent.ApprovalGranted;
import dev.marshal.engine.EngineEvent.CompensationDone;
import dev.marshal.engine.EngineEvent.NodeFailed;
import dev.marshal.engine.EngineEvent.NodeSucceeded;
import dev.marshal.engine.EngineEvent.ResumeRequested;
import dev.marshal.engine.EngineEvent.RetryTimerFired;
import dev.marshal.engine.EngineEvent.RunStarted;
import dev.marshal.engine.EngineEvent.StopRequested;
import dev.marshal.graph.GraphLoader;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Scheduler attacks found by an adversarial review (2026-12-07), kept as regressions: each test asserts the
 * attack now fails.
 */
class SchedulerAdversarialTest {

    static final Budget BUDGET = new Budget(10_000_000, 100, 36_000, 20);

    static NodeSpec spec(String id, NodeKind kind, int maxAttempts, String... deps) {
        return new NodeSpec(
                id,
                Stage.IMPLEMENTATION,
                kind,
                "implementer",
                List.of(deps),
                JoinPolicy.ALL_SUCCEED,
                maxAttempts,
                0,
                null,
                Duration.ofMinutes(5),
                Set.of(),
                id);
    }

    /** A (agent) -> H (human) -> B (agent). */
    static GraphSpec tiny() {
        return new GraphSpec(
                "tiny",
                List.of(
                        spec("A", NodeKind.AGENT, 3),
                        spec("H", NodeKind.HUMAN, 1, "A"),
                        spec("B", NodeKind.AGENT, 3, "H")),
                false);
    }

    RunState s;
    List<Command> last = new ArrayList<>();

    void apply(EngineEvent e) {
        Scheduler.Step st = Scheduler.step(s, e);
        s = st.state();
        last = st.commands();
    }

    static List<String> starts(List<Command> cmds) {
        return cmds.stream()
                .filter(c -> c instanceof StartNode)
                .map(c -> ((StartNode) c).node())
                .toList();
    }

    static NodeSucceeded ok(String node, int attempt, Usage u) {
        return new NodeSucceeded(node, attempt, Map.of(), Set.of(), u);
    }

    /** ADR-003: implementation tasks run one at a time, so a diamond plan is refused. */
    @Test
    void aDiamondTaskPlanIsRefused() {
        GraphSpec sdlc = GraphLoader.load(Path.of("../graph/sdlc.v3.yaml"));
        List<NodeSpec> diamond =
                List.of(SchedulerTest.task("I1"), SchedulerTest.task("I2"), SchedulerTest.task("I3", "I1", "I2"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> sdlc.splice("IMPL", diamond))
                .isInstanceOf(dev.marshal.graph.GraphException.class)
                .hasMessageContaining("chain");
        List<NodeSpec> chain = List.of(SchedulerTest.task("I1"), SchedulerTest.task("I2", "I1"));
        assertThat(sdlc.splice("IMPL", chain).node("I2").deps()).containsExactly("I1");
    }

    /** An escalation survives a stop: a resume never turns it into a fresh attempt past maxAttempts. */
    @Test
    void stopAndResumeDoNotClearAnEscalation() {
        s = RunState.create("r", tiny());
        apply(new RunStarted(s.graph().hash(), BUDGET));
        for (int i = 0; i < 20 && s.node("A").status() != NodeStatus.ESCALATED; i++) {
            NodeState n = s.node("A");
            if (n.status() == NodeStatus.RUNNING) {
                apply(new NodeFailed("A", n.attempt(), FailureKind.PERMANENT, null, "bad", Usage.NONE));
            } else if (n.status() == NodeStatus.COMPENSATING) {
                apply(new CompensationDone("A", n.attempt()));
            } else if (n.status() == NodeStatus.RETRY_WAIT) {
                apply(new RetryTimerFired("A", n.attempt()));
            }
        }
        assertThat(s.node("A").status()).isEqualTo(NodeStatus.ESCALATED);
        apply(new StopRequested("op"));
        assertThat(s.status()).isEqualTo(RunStatus.STOPPED_SAFE);
        apply(new ResumeRequested("human:op"));
        assertThat(starts(last)).isEmpty();
        assertThat(s.node("A").status()).isEqualTo(NodeStatus.ESCALATED);
        assertThat(s.status()).isEqualTo(RunStatus.AWAITING_HUMAN);
    }

    /** After a budget stop, a resume does not buy more work while spend is over the cap. */
    @Test
    void aResumeCannotSpendPastTheBudget() {
        s = RunState.create(
                "r",
                new GraphSpec(
                        "chain", List.of(spec("A", NodeKind.AGENT, 3), spec("B", NodeKind.AGENT, 3, "A")), false));
        apply(new RunStarted(s.graph().hash(), new Budget(1_000_000, 1.0, 36_000, 20)));
        apply(ok("A", 1, new Usage(10, 5.0, 1))); // 5 USD against a 1 USD cap
        assertThat(s.status()).isEqualTo(RunStatus.STOPPED_SAFE);
        apply(new ResumeRequested("human:op"));
        assertThat(starts(last)).isEmpty();
        assertThat(s.status()).isEqualTo(RunStatus.STOPPED_SAFE);
    }

    /** Late spend that crosses the cap stops new work too, even when an approval is what would start it. */
    @Test
    void lateSpendOverTheBudgetBlocksWorkAfterAnApproval() {
        s = RunState.create("r", tiny());
        apply(new RunStarted(s.graph().hash(), new Budget(1_000_000, 1.0, 36_000, 20)));
        apply(ok("A", 1, new Usage(1, 0.5, 1)));
        apply(new NodeFailed("A", 0, FailureKind.PERMANENT, null, "late", new Usage(1, 5.0, 1)));
        apply(new ApprovalGranted("H", "q", "human:alice"));
        assertThat(starts(last)).isEmpty();
        assertThat(s.status()).isIn(RunStatus.STOPPING, RunStatus.STOPPED_SAFE);
    }
}
