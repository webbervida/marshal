package dev.marshal.graph;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The graph hash is bound into signed approvals and checked on replay, so it must not depend on JVM state. */
class GraphHashStabilityTest {

    static NodeSpec task(LinkedHashSet<String> reqs) {
        return new NodeSpec(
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
                reqs,
                "t");
    }

    @Test
    void reqOrderDoesNotChangeTheHash() {
        GraphSpec base = GraphLoader.load(Path.of("../graph/sdlc.v1.yaml"));
        var a = new LinkedHashSet<>(List.of("REQ-003", "REQ-001", "REQ-002"));
        var b = new LinkedHashSet<>(List.of("REQ-002", "REQ-003", "REQ-001"));
        assertThat(base.splice("IMPL", List.of(task(a))).hash())
                .isEqualTo(base.splice("IMPL", List.of(task(b))).hash());
    }

    @Test
    void hashIsIdenticalInAFreshJvm() throws Exception {
        GraphSpec base = GraphLoader.load(Path.of("../graph/sdlc.v1.yaml"));
        var reqs = new LinkedHashSet<>(List.of("REQ-009", "REQ-001", "REQ-030", "REQ-012", "REQ-002", "REQ-020"));
        String here = base.splice("IMPL", List.of(task(reqs))).hash();
        // Compute the same hash in a separate JVM (different Set iteration salt) and compare.
        Path out = Files.createTempFile("graphhash", ".txt");
        String cp = System.getProperty("java.class.path");
        Process p = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        cp,
                        HashMain.class.getName(),
                        out.toString())
                .inheritIO()
                .start();
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readString(out).strip()).isEqualTo(here);
    }

    /** Entry point for the fresh-JVM check. */
    public static final class HashMain {
        public static void main(String[] args) throws Exception {
            GraphSpec base = GraphLoader.load(Path.of("../graph/sdlc.v1.yaml"));
            var reqs = new LinkedHashSet<>(List.of("REQ-009", "REQ-001", "REQ-030", "REQ-012", "REQ-002", "REQ-020"));
            Files.writeString(
                    Path.of(args[0]), base.splice("IMPL", List.of(task(reqs))).hash());
        }
    }
}
