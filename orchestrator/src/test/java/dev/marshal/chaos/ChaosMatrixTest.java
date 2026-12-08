package dev.marshal.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.graph.GraphLoader;
import dev.marshal.graph.GraphSpec;
import dev.marshal.store.InMemoryEventLog;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** The chaos matrix runs in the normal test suite too (in memory), so a regression in recovery fails the build. */
class ChaosMatrixTest {

    static final GraphSpec G = GraphLoader.load(Path.of("../graph/sdlc.v2.yaml"));

    static void pass(ChaosCommand.Outcome o) {
        assertThat(o.pass())
                .as(o.name() + ": expected " + o.expected() + ", observed " + o.observed())
                .isTrue();
    }

    @Test
    void crashBeforeSideEffect() throws Exception {
        pass(ChaosCommand.crashBeforeEffect(new InMemoryEventLog(), G, "c1"));
    }

    @Test
    void crashAfterSideEffect() throws Exception {
        pass(ChaosCommand.crashAfterEffect(new InMemoryEventLog(), G, "c2"));
    }

    @Test
    void parallelBranchFails() throws Exception {
        pass(ChaosCommand.parallelBranchFails(new InMemoryEventLog(), G, "c3"));
    }

    @Test
    void compensationFails() throws Exception {
        pass(ChaosCommand.compensationFails(new InMemoryEventLog(), G, "c4"));
    }

    @Test
    void approvalTimesOut() throws Exception {
        pass(ChaosCommand.approvalTimeout(new InMemoryEventLog(), G, "c5"));
    }

    @Test
    void stopDuringFanOut() throws Exception {
        pass(ChaosCommand.stopDuringFanOut(new InMemoryEventLog(), G, "c6"));
    }

    @Test
    void providerOutage() throws Exception {
        pass(ChaosCommand.providerOutage(new InMemoryEventLog(), G, "c7"));
    }

    @Test
    void upstreamMovesDuringFanOut() throws Exception {
        pass(ChaosCommand.upstreamMoves(new InMemoryEventLog(), G, "c8"));
    }
}
