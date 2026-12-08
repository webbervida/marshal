package dev.marshal.graph;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** A run's state is a fold of its log over the graph it started with, so a used graph file may never change. */
class GraphImmutabilityTest {

    @Test
    void everyGraphFileStillHasItsRecordedHash() throws Exception {
        int checked = 0;
        for (String line : Files.readAllLines(Path.of("../graph/HASHES"))) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\\s+");
            assertThat(GraphLoader.load(Path.of("../graph", parts[0])).hash())
                    .as(parts[0])
                    .isEqualTo(parts[1]);
            checked++;
        }
        assertThat(checked).isGreaterThanOrEqualTo(3);
    }
}
