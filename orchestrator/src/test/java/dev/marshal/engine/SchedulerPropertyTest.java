package dev.marshal.engine;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.engine.Command.Compensate;
import dev.marshal.engine.Command.StartNode;
import dev.marshal.engine.EngineEvent.ApprovalGranted;
import dev.marshal.engine.EngineEvent.ApprovalRejected;
import dev.marshal.engine.EngineEvent.NodeFailed;
import dev.marshal.engine.EngineEvent.StopRequested;
import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Seeded property test over the pure step function: random DAGs, random fault schedules, random
 * operator stops. A failing seed is printed so it can be replayed exactly.
 */
class SchedulerPropertyTest {

    static final int SEEDS = 500;
    static final int[] TOTAL_FAILURES_CHECKED = {0};

    @Test
    void invariantsHoldOnRandomGraphsAndFaults() {
        for (long seed = 1; seed <= SEEDS; seed++) {
            try {
                runOne(seed);
            } catch (AssertionError | RuntimeException e) {
                throw new AssertionError("failing seed " + seed + ": " + e.getMessage(), e);
            }
        }
        // Guard against a vacuous run: the fault injector must actually have exercised compensation.
        assertThat(TOTAL_FAILURES_CHECKED[0]).isGreaterThan(SEEDS / 2);
    }

    static GraphSpec randomGraph(Random r) {
        List<NodeSpec> nodes = new ArrayList<>();
        int n = 8 + r.nextInt(10);
        Stage[] stages = Stage.values();
        for (int i = 0; i < n; i++) {
            String id = "N" + i;
            List<String> deps = new ArrayList<>();
            for (int j = Math.max(0, i - 4); j < i; j++) {
                if (r.nextInt(3) == 0) {
                    deps.add("N" + j);
                }
            }
            if (deps.isEmpty() && i > 0) {
                deps.add("N" + (i - 1));
            }
            boolean last = i == n - 1;
            NodeKind kind = last ? NodeKind.HUMAN : r.nextInt(3) == 0 ? NodeKind.GATE : NodeKind.AGENT;
            Stage stage = i < stages.length ? stages[i] : stages[r.nextInt(stages.length)];
            String rework = null;
            if (kind == NodeKind.GATE && !deps.isEmpty() && r.nextBoolean()) {
                rework = deps.get(0);
            }
            nodes.add(new NodeSpec(
                    id,
                    stage,
                    kind,
                    "role",
                    deps,
                    JoinPolicy.ALL_SUCCEED,
                    1 + r.nextInt(3),
                    rework == null ? 0 : 1 + r.nextInt(2),
                    rework,
                    Duration.ofMinutes(5),
                    Set.of(),
                    ""));
        }
        return new GraphSpec("random", nodes);
    }

    static void runOne(long seed) {
        Random r = new Random(seed);
        GraphSpec g = randomGraph(r);
        Sim sim = new Sim(g);
        double failRate = r.nextDouble() * 0.4;
        sim.script = c -> {
            if (r.nextDouble() < failRate) {
                FailureKind k = FailureKind.values()[r.nextInt(4)]; // TRANSIENT, PERMANENT, STALLED, POLICY
                return Sim.failure(c, k, "fault");
            }
            return Sim.success(c);
        };
        sim.autoApprove = false;
        sim.start(new Budget(Long.MAX_VALUE, Double.MAX_VALUE, Long.MAX_VALUE, 50));
        int guard = 0;
        boolean stopped = false;
        while (guard++ < 200) {
            sim.drain(5_000);
            RunState s = sim.state;
            if (!stopped && r.nextInt(10) == 0 && s.status() == RunStatus.RUNNING) {
                stopped = true;
                sim.apply(new StopRequested("operator"));
                continue;
            }
            List<String> awaiting = s.nodes().entrySet().stream()
                    .filter(e -> e.getValue().status() == NodeStatus.AWAITING_APPROVAL)
                    .map(e -> e.getKey())
                    .sorted()
                    .toList();
            if (!awaiting.isEmpty()) {
                String node = awaiting.get(0);
                if (r.nextInt(4) == 0) {
                    sim.apply(new ApprovalRejected(node, "q", "human:t", "no"));
                } else {
                    sim.apply(new ApprovalGranted(node, "q", "human:t"));
                }
                continue;
            }
            if (s.status() == RunStatus.STOPPED_SAFE && r.nextBoolean()) {
                sim.apply(new EngineEvent.ResumeRequested("human:t"));
                continue;
            }
            break;
        }
        checkInvariants(sim, g);
    }

    static void checkInvariants(Sim sim, GraphSpec g) {
        RunState end = sim.state;
        // 1. Effects are unique: no StartNode / Compensate idempotency key is ever issued twice.
        Set<String> keys = new HashSet<>();
        sim.stepCommands.stream()
                .flatMap(List::stream)
                .filter(c -> c instanceof StartNode || c instanceof Compensate)
                .forEach(c -> assertThat(keys.add(c.key()))
                        .as("duplicate effect %s", c.key())
                        .isTrue());

        // 2. Dependencies respected, 3. projection == rebuild from the log, and
        // 4. every *current* failed agent attempt is compensated exactly once, for that attempt.
        Set<String> compensated = new HashSet<>();
        sim.stepCommands.stream()
                .flatMap(List::stream)
                .filter(c -> c instanceof Compensate)
                .forEach(c -> compensated.add(c.key()));
        int checkedFailures = 0;
        RunState replay = RunState.create("run-1", g);
        for (int i = 0; i < sim.events.size(); i++) {
            EngineEvent ev = sim.events.get(i);
            if (ev instanceof NodeFailed f && replay.graph().node(f.node()).kind() == NodeKind.AGENT) {
                NodeState before = replay.node(f.node());
                if (before.status() == NodeStatus.RUNNING && before.attempt() == f.attempt()) {
                    checkedFailures++;
                    assertThat(compensated)
                            .as("compensation for %s#%d", f.node(), f.attempt())
                            .contains("run-1:" + f.node() + ":" + f.attempt() + ":compensate");
                }
            }
            Scheduler.Step step = Scheduler.step(replay, ev);
            assertThat(step.commands()).isEqualTo(sim.stepCommands.get(i));
            for (Command c : step.commands()) {
                if (c instanceof StartNode s) {
                    for (String d : step.state().graph().node(s.node()).deps()) {
                        assertThat(step.state().node(d).status().satisfied())
                                .as("%s started before dependency %s", s.node(), d)
                                .isTrue();
                    }
                }
            }
            replay = step.state();
        }
        assertThat(replay.nodes()).isEqualTo(end.nodes());
        assertThat(replay.status()).isEqualTo(end.status());
        TOTAL_FAILURES_CHECKED[0] += checkedFailures;

        // 5. A safe stop leaves nothing running.
        if (end.status() == RunStatus.STOPPED_SAFE) {
            assertThat(end.nodes().values()).noneMatch(n -> n.status().active());
        }
        // 6. No success without a human signature on every human node (no release without sign-off).
        if (end.status() == RunStatus.SUCCEEDED) {
            g.topologicalOrder().stream()
                    .filter(id -> g.node(id).kind() == NodeKind.HUMAN)
                    .forEach(id -> assertThat(sim.events)
                            .anyMatch(e ->
                                    e instanceof ApprovalGranted a && a.node().equals(id)));
        }
        // 7. The run always settles in a state a human can act on; it never hangs "RUNNING" with nothing in flight.
        if (end.status() == RunStatus.RUNNING) {
            assertThat(end.nodes().values()).anyMatch(n -> n.status().active() || n.status() == NodeStatus.RETRY_WAIT);
        }
    }
}
