package dev.marshal.agents;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.util.Hashing;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Runs record the hash of every prompt they used; a prompt file may never change after that (new version instead). */
class PromptImmutabilityTest {

    @Test
    void everyPromptFileStillHasItsRecordedHash() throws Exception {
        int checked = 0;
        for (String line : Files.readAllLines(Path.of("../prompts/HASHES"))) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] p = line.split("\\s+");
            assertThat(Hashing.sha256(Files.readAllBytes(Path.of("../prompts", p[0]))))
                    .as(p[0])
                    .isEqualTo(p[1]);
            checked++;
        }
        try (var files = Files.list(Path.of("../prompts"))) {
            long mdFiles = files.filter(f -> f.toString().endsWith(".md")).count();
            assertThat(checked).as("every prompt file is pinned").isEqualTo(mdFiles);
        }
    }
}
