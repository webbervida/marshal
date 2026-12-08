package dev.marshal.graph;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Malformed graphs found by an adversarial review (2026-12-07): each must be refused with a GraphException. */
class GraphLoaderStrictTest {

    @Test
    void aRepeatedKeyIsRefusedInsteadOfSilentlyDroppingAnEdge() {
        String yaml = """
                name: g
                requireAllStages: false
                nodes:
                  - {id: A, stage: REQUIREMENTS, kind: AGENT, role: analyst, deps: [], maxAttempts: 1}
                  - {id: B, stage: REQUIREMENTS, kind: AGENT, role: analyst, deps: [A], deps: [], maxAttempts: 1}
                """;
        assertThatThrownBy(() -> GraphLoader.parse(yaml)).isInstanceOf(GraphException.class);
    }

    @Test
    void aGraphWithoutNodesOrNameIsAGraphException() {
        assertThatThrownBy(() -> GraphLoader.parse("name: g\n")).isInstanceOf(GraphException.class);
        assertThatThrownBy(() -> GraphLoader.parse("nodes: []\n")).isInstanceOf(GraphException.class);
    }
}
