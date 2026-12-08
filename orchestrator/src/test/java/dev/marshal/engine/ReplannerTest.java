package dev.marshal.engine;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.graph.GraphSpec;
import dev.marshal.graph.JoinPolicy;
import dev.marshal.graph.NodeKind;
import dev.marshal.graph.NodeSpec;
import dev.marshal.graph.Stage;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReplannerTest {

    static NodeSpec n(String id, Stage stage, List<String> deps, String... reqs) {
        return new NodeSpec(
                id,
                stage,
                NodeKind.AGENT,
                "r",
                deps,
                JoinPolicy.ALL_SUCCEED,
                3,
                0,
                null,
                Duration.ofMinutes(5),
                Set.of(reqs),
                "");
    }

    /** spec -> design(*) -> I1(REQ-001) -> I2(REQ-002, CTX:platform-catalog) -> tests -> docs(*) ... */
    static final GraphSpec G = new GraphSpec(
            "t",
            List.of(
                    n("SPEC", Stage.REQUIREMENTS, List.of()),
                    n("DESIGN", Stage.ARCHITECTURE_DESIGN, List.of("SPEC"), "*"),
                    n("I1", Stage.IMPLEMENTATION, List.of("DESIGN"), "REQ-001"),
                    n("I2", Stage.IMPLEMENTATION, List.of("DESIGN"), "REQ-002", "CTX:platform-catalog"),
                    n("TEST", Stage.TESTING, List.of("I1", "I2")),
                    n("DOCS", Stage.DOCUMENTATION, List.of("SPEC")),
                    n("RR", Stage.RELEASE_READINESS, List.of("TEST", "DOCS"))));

    static Map<String, NodeStatus> allDone() {
        Map<String, NodeStatus> m = new LinkedHashMap<>();
        G.topologicalOrder().forEach(id -> m.put(id, NodeStatus.SUCCEEDED));
        return m;
    }

    @Test
    void orgContextChangeInvalidatesOnlyTheDeclaringTaskAndDownstream() {
        var p = Replanner.plan(
                "platform-ratelimit merged",
                G,
                Map.of("REQ-001", "a", "REQ-002", "b", "CTX:platform-catalog", "v1"),
                Map.of("REQ-001", "a", "REQ-002", "b", "CTX:platform-catalog", "v2"),
                allDone());
        assertThat(p.invalidated()).containsExactlyInAnyOrder("I2", "TEST", "RR");
        assertThat(p.reused()).contains("SPEC", "DESIGN", "I1", "DOCS");
        assertThat(p.reqDiff()).containsEntry("CTX:platform-catalog", "changed");
    }

    @Test
    void specChangeInvalidatesWholeSpecConsumersButNotUnrelatedDocsDraft() {
        var p = Replanner.plan(
                "clarification answered",
                G,
                Map.of("REQ-001", "a", "REQ-002", "b"),
                Map.of("REQ-001", "a2", "REQ-002", "b"),
                allDone());
        assertThat(p.invalidated()).containsExactlyInAnyOrder("DESIGN", "I1", "I2", "TEST", "RR");
        assertThat(p.reused()).containsExactlyInAnyOrder("SPEC", "DOCS");
    }

    @Test
    void addedAndRemovedReqsAreChanges() {
        var p = Replanner.plan("scope", G, Map.of("REQ-001", "a"), Map.of("REQ-001", "a", "REQ-009", "z"), allDone());
        assertThat(p.reqDiff()).containsEntry("REQ-009", "added");
        var q = Replanner.plan("scope", G, Map.of("REQ-001", "a", "REQ-002", "b"), Map.of("REQ-001", "a"), allDone());
        assertThat(q.reqDiff()).containsEntry("REQ-002", "removed");
    }

    @Test
    void nothingChangedMeansNothingInvalidated() {
        var p = Replanner.plan("noop", G, Map.of("REQ-001", "a"), Map.of("REQ-001", "a"), allDone());
        assertThat(p.invalidated()).isEmpty();
        assertThat(p.reused()).hasSize(G.size());
    }

    @Test
    void pendingNodesAreNotInvalidatedTheyJustRunLater() {
        Map<String, NodeStatus> st = allDone();
        st.put("I2", NodeStatus.PENDING);
        st.put("TEST", NodeStatus.PENDING);
        st.put("RR", NodeStatus.PENDING);
        var p = Replanner.plan(
                "ctx", G, Map.of("CTX:platform-catalog", "v1"), Map.of("CTX:platform-catalog", "v2"), st);
        assertThat(p.invalidated()).isEmpty();
    }

    @Test
    void schedulerAppliesAMidRunReplanAndReusesTheRest() {
        Sim sim = new Sim(G);
        sim.script = c ->
                c.node().equals("TEST") ? null : Sim.success(c); // tests still running when the platform team merges
        sim.start(Budget.unlimitedForTests()).drain(1000);
        assertThat(sim.state.node("TEST").status()).isEqualTo(NodeStatus.RUNNING);
        Map<String, NodeStatus> st = new LinkedHashMap<>();
        sim.state.nodes().forEach((k, v) -> st.put(k, v.status()));
        var p = Replanner.plan(
                "platform-ratelimit merged",
                G,
                Map.of("CTX:platform-catalog", "v1"),
                Map.of("CTX:platform-catalog", "v2"),
                st);
        assertThat(p.invalidated()).containsExactlyInAnyOrder("I2", "TEST");
        sim.script = Sim::success;
        sim.apply(p);
        sim.drain(1000);
        assertThat(sim.cancels).extracting(Command.CancelNode::node).contains("TEST");
        assertThat(sim.state.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(sim.startCount.get("I2")).isEqualTo(2);
        assertThat(sim.startCount.get("I1")).isEqualTo(1);
        assertThat(sim.state.node("I2").version()).isEqualTo(2);
    }

    @Test
    void aFinishedRunIsNotReopenedByAReplan() {
        Sim sim = new Sim(G);
        sim.start(Budget.unlimitedForTests()).drain(1000);
        var p = Replanner.plan(
                "late change", G, Map.of("REQ-001", "a"), Map.of("REQ-001", "b"), Map.of("I1", NodeStatus.SUCCEEDED));
        sim.apply(p);
        sim.drain(1000);
        assertThat(sim.state.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(sim.startCount.get("I1")).isEqualTo(1); // a change after sign-off is a new run, not a reopened one
    }
}
