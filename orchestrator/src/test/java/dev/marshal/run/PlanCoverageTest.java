package dev.marshal.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

/** Chain c1's B4: a REQ only documentation can meet must not be forced onto an implementer task. */
class PlanCoverageTest {

    static final String PLAN = """
            tasks:
              - {id: I1, title: tests, reqs: [REQ-002], deps: [], description: x, done_when: y}
            writer_reqs: [REQ-001]
            """;

    static JsonNode spec() throws Exception {
        return LiveExecutor.YAML.readTree("reqs: [{id: REQ-001}, {id: REQ-002}]");
    }

    @Test
    void aDocumentationReqOwnedByTheWriterCountsAsCovered() throws Exception {
        assertThat(LiveExecutor.writerReqs(PLAN)).containsExactly("REQ-001");
        LiveExecutor.checkCoverage(LiveExecutor.parseTasks(PLAN), LiveExecutor.writerReqs(PLAN), spec());
    }

    @Test
    void aReqCannotBeOwnedByATaskAndTheWriter() throws Exception {
        String both = PLAN.replace("writer_reqs: [REQ-001]", "writer_reqs: [REQ-001, REQ-002]");
        assertThatThrownBy(() -> LiveExecutor.checkCoverage(
                        LiveExecutor.parseTasks(both), LiveExecutor.writerReqs(both), spec()))
                .hasMessageContaining("REQ-002 is owned by more than one task");
    }

    @Test
    void anUncoveredReqIsStillRefused() throws Exception {
        String none = PLAN.replace("writer_reqs: [REQ-001]", "writer_reqs: []");
        assertThatThrownBy(() -> LiveExecutor.checkCoverage(
                        LiveExecutor.parseTasks(none), LiveExecutor.writerReqs(none), spec()))
                .hasMessageContaining("REQ-001 is not covered by any task");
    }
}
