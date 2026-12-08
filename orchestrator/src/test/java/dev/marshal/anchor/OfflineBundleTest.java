package dev.marshal.anchor;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.host.Proc;
import dev.marshal.host.ProcResult;
import dev.marshal.store.EventLog;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The exported bundle verifies with plain git and openssl, exactly as VERIFY.txt says. */
class OfflineBundleTest {

    @TempDir
    Path dir;

    @Test
    void aReviewerCanVerifyTheBundleWithStockToolsOffline() throws IOException {
        AnchorKey key = AnchorKey.create(dir, "anchor");
        GitAnchorRepo git = new GitAnchorRepo(dir.resolve("anchors.git"), TagPublisher.LOCAL_ONLY);
        TsaStore store = new TsaStore(dir.resolve("tsa"));
        EventLog log = new InMemoryEventLog();
        log.append(NewEvent.of("run-1", "orchestrator", "t", Json.tree(Map.of("i", 1))));
        try (LocalTsa tsa = LocalTsa.start(dir)) {
            TimestampAuthority authority = new TimestampAuthority(tsa.url(), tsa.caFile());
            new Anchorer(log, Clock.systemUTC())
                    .anchor(
                            "run-1",
                            List.of(
                                    new Anchorer.Sink("git", s -> git.create(s, key.key())),
                                    new Anchorer.Sink("tsa", s -> store.save(authority.stamp(s)))));

            Path out = dir.resolve("bundle");
            OfflineBundle.export("run-1", git, key.allowedSigners(), store, tsa.caFile(), out);

            assertThat(Files.readString(out.resolve("VERIFY.txt"))).contains("tag -v", "openssl ts -verify");
            Proc.of("git", "init", "-q", "--bare", "check.git").withDir(out).runChecked();
            Proc.of("git", "-C", "check.git", "fetch", "-q", "../anchors.bundle", "refs/tags/*:refs/tags/*")
                    .withDir(out)
                    .runChecked();
            ProcResult tag = Proc.of(
                            "git",
                            "-C",
                            "check.git",
                            "-c",
                            "gpg.ssh.allowedSignersFile=../git_allowed_signers",
                            "tag",
                            "-v",
                            "marshal/run-1/1")
                    .withDir(out)
                    .run();
            assertThat(tag.exitCode()).as(tag.stderr()).isZero();
            assertThat(tag.stderr()).contains("Good \"git\" signature");

            Path tsaOut = out.resolve("tsa");
            for (String[] check : new String[][] {{"-queryfile", "1.tsq"}, {"-data", "1.statement.json"}}) {
                ProcResult r = Proc.of(
                                "openssl", "ts", "-verify", "-in", "1.tsr", check[0], check[1], "-CAfile", "tsa-ca.pem")
                        .withDir(tsaOut)
                        .run();
                assertThat(r.stdoutText()).as(r.stderr()).contains("Verification: OK");
            }
        }
    }
}
