package dev.marshal.anchor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.marshal.host.ProcException;
import dev.marshal.util.Hashing;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Signed anchor tags in a real git repository. */
class GitAnchorRepoTest {

    @TempDir
    Path dir;

    AnchorStatement statement(String run, long seq) {
        return new AnchorStatement(run, seq, Hashing.sha256(run + seq), Instant.now());
    }

    @Test
    void createdTagsAreListedInSeqOrderAndVerify() throws IOException {
        AnchorKey key = AnchorKey.create(dir, "anchor");
        List<String> published = new ArrayList<>();
        GitAnchorRepo repo = new GitAnchorRepo(dir.resolve("anchors.git"), (r, tag) -> published.add(tag));

        GitTagAnchor a10 = repo.create(statement("run-1", 10), key.key());
        GitTagAnchor a2 = repo.create(statement("run-1", 2), key.key());
        repo.create(statement("run-2", 1), key.key());

        assertThat(repo.list("run-1")).containsExactly(a2, a10);
        assertThat(a10.tagName()).isEqualTo("marshal/run-1/10");
        assertThat(published).containsExactly("marshal/run-1/10", "marshal/run-1/2", "marshal/run-2/1");
        assertThat(repo.signatureProblem(a10, key.allowedSigners())).isNull();
        assertThat(repo.list("run-unknown")).isEmpty();
    }

    @Test
    void aTagSignedByAnUntrustedKeyDoesNotVerify() throws IOException {
        AnchorKey trusted = AnchorKey.create(dir, "trusted");
        AnchorKey attacker = AnchorKey.create(dir, "attacker");
        GitAnchorRepo repo = new GitAnchorRepo(dir.resolve("anchors.git"), TagPublisher.LOCAL_ONLY);

        GitTagAnchor forged = repo.create(statement("run-1", 5), attacker.key());

        assertThat(repo.signatureProblem(forged, trusted.allowedSigners())).isNotNull();
    }

    @Test
    void anAnchorTagIsNeverReplaced() throws IOException {
        AnchorKey key = AnchorKey.create(dir, "anchor");
        GitAnchorRepo repo = new GitAnchorRepo(dir.resolve("anchors.git"), TagPublisher.LOCAL_ONLY);
        repo.create(statement("run-1", 5), key.key());

        assertThatThrownBy(() -> repo.create(statement("run-1", 5), key.key())).isInstanceOf(ProcException.class);
    }

    @Test
    void hooksInTheRepositoryNeverRun() throws IOException {
        AnchorKey key = AnchorKey.create(dir, "anchor");
        Path repoDir = dir.resolve("anchors.git");
        GitAnchorRepo repo = new GitAnchorRepo(repoDir, TagPublisher.LOCAL_ONLY);
        repo.create(statement("run-1", 1), key.key());
        Path marker = dir.resolve("hook-ran");
        Path hook = Files.writeString(
                repoDir.resolve("hooks").resolve("reference-transaction"), "#!/bin/sh\ntouch " + marker + "\n");
        hook.toFile().setExecutable(true);

        repo.create(statement("run-1", 2), key.key());

        assertThat(marker).doesNotExist();
    }
}
