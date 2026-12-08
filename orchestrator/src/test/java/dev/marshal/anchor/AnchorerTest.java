package dev.marshal.anchor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.anchor.Anchorer.Result;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Json;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Anchoring never fails a run: every sink ends as recorded or pending. */
class AnchorerTest {

    @TempDir
    Path dir;

    final EventLog log = new InMemoryEventLog();
    final Anchorer anchorer = new Anchorer(log, Clock.systemUTC());

    String runWith(int n) {
        for (int i = 0; i < n; i++) {
            log.append(NewEvent.of("run-1", "orchestrator", "t", Json.tree(Map.of("i", i))));
        }
        return "run-1";
    }

    @Test
    void theHeadIsAnchoredToGitAndTsaAndBothAreRecorded() throws IOException {
        AnchorKey key = AnchorKey.create(dir, "anchor");
        GitAnchorRepo git = new GitAnchorRepo(dir.resolve("anchors.git"), TagPublisher.LOCAL_ONLY);
        TsaStore store = new TsaStore(dir.resolve("tsa"));
        try (LocalTsa tsa = LocalTsa.start(dir)) {
            TimestampAuthority authority = new TimestampAuthority(tsa.url(), tsa.caFile());
            String run = runWith(4);
            Event head = log.head(run).orElseThrow();

            Anchorer.Outcome outcome = anchorer.anchor(
                    run,
                    List.of(
                            new Anchorer.Sink("git", s -> git.create(s, key.key())),
                            new Anchorer.Sink("tsa", s -> store.save(authority.stamp(s)))));

            assertThat(outcome.results()).allMatch(r -> r instanceof Result.Made);
            assertThat(outcome.statement().seq()).isEqualTo(4);
            assertThat(outcome.statement().headHash()).isEqualTo(head.hash());
            List<Event> events = log.readAfter(run, 4);
            assertThat(events).extracting(Event::type).containsExactly("anchor.recorded", "anchor.recorded");
            JsonNode git0 = events.get(0).payload();
            assertThat(git0.get("tag").asText()).isEqualTo("marshal/run-1/4");
            assertThat(git0.get("head_hash").asText()).isEqualTo(head.hash());
            assertThat(store.list(run)).hasSize(1);
        }
    }

    @Test
    void anUnreachableTsaOrMissingKeyLeavesThatAnchorPendingAndTheRestProceeds() throws IOException {
        AnchorKey key = AnchorKey.create(dir, "anchor");
        GitAnchorRepo git = new GitAnchorRepo(dir.resolve("anchors.git"), TagPublisher.LOCAL_ONLY);
        String run = runWith(2);
        try (LocalTsa tsa = LocalTsa.start(dir)) {
            tsa.failWith(500);
            TimestampAuthority authority = new TimestampAuthority(tsa.url(), tsa.caFile());

            Anchorer.Outcome outcome = anchorer.anchor(
                    run,
                    List.of(
                            new Anchorer.Sink("git", s -> git.create(s, key.key())),
                            new Anchorer.Sink("tsa", authority::stamp),
                            new Anchorer.Sink("git-mirror", s -> {
                                throw new IllegalStateException("no signing key");
                            })));

            assertThat(outcome.results().get(0)).isInstanceOf(Result.Made.class);
            assertThat(outcome.results().get(1)).isInstanceOf(Result.Pending.class);
            assertThat(((Result.Pending) outcome.results().get(1)).reason()).contains("500");
            List<Event> events = log.readAfter(run, 2);
            assertThat(events)
                    .extracting(Event::type)
                    .containsExactly("anchor.recorded", "anchor.pending", "anchor.pending");
            assertThat(events.get(2).payload().get("reason").asText()).isEqualTo("no signing key");
        }
    }

    @Test
    void aBrokenChainIsNeverAnchored() {
        EventLog broken = new BrokenLog(log);
        String run = runWith(2);

        Anchorer.Outcome outcome = new Anchorer(broken, Clock.systemUTC())
                .anchor(run, List.of(new Anchorer.Sink("git", s -> {
                    throw new AssertionError("must not be called");
                })));

        assertThat(outcome.chain().ok()).isFalse();
        assertThat(outcome.results()).isEmpty();
        assertThat(log.read(run)).hasSize(2);
    }
}
