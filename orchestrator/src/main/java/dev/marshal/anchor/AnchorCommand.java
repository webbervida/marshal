package dev.marshal.anchor;

import dev.marshal.anchor.Anchorer.Result;
import dev.marshal.host.DatabaseEnv;
import dev.marshal.store.JdbcEventLog;
import java.io.PrintWriter;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * {@code marshal anchor}: anchor a run's current head to a signed git tag and, unless {@code
 * --no-tsa}, an RFC 3161 timestamp. Exit codes: 0 the head was anchored or recorded as pending
 * (pending is not an integrity failure); 1 the chain does not verify, so nothing was anchored.
 */
@Command(
        name = "anchor",
        mixinStandardHelpOptions = true,
        description = "Anchor a run's head hash outside the database (signed git tag, RFC 3161 timestamp).")
public final class AnchorCommand implements Callable<Integer> {

    @Spec
    CommandSpec spec;

    @Mixin
    AnchorLocations locations;

    @Option(names = "--run", required = true, description = "run id")
    String runId;

    @Option(
            names = "--key",
            defaultValue = "${env:MARSHAL_ANCHOR_KEY}",
            description =
                    "SSH key that signs anchor tags: private key, or .pub held in ssh-agent (default: env MARSHAL_ANCHOR_KEY)")
    Path key;

    @Option(
            names = "--tsa",
            defaultValue = "${env:MARSHAL_TSA_URL}",
            description = "TSA URL (default: env MARSHAL_TSA_URL)")
    URI tsaUrl;

    @Option(names = "--no-tsa", description = "do not request a timestamp")
    boolean noTsa;

    @Override
    public Integer call() {
        if (!noTsa && (tsaUrl == null || locations.tsaCa == null)) {
            throw new ParameterException(spec.commandLine(), "give --tsa and --tsa-ca, or --no-tsa");
        }
        List<Anchorer.Sink> sinks = new ArrayList<>();
        GitAnchorRepo git = locations.git();
        sinks.add(new Anchorer.Sink("git", s -> {
            if (key == null) {
                throw new IllegalStateException("no signing key (--key or MARSHAL_ANCHOR_KEY)");
            }
            return git.create(s, key);
        }));
        if (!noTsa) {
            TimestampAuthority tsa = new TimestampAuthority(tsaUrl, locations.tsaCa);
            TsaStore store = locations.tsa();
            sinks.add(new Anchorer.Sink("tsa", s -> store.save(tsa.stamp(s))));
        }
        Anchorer.Outcome outcome =
                new Anchorer(new JdbcEventLog(DatabaseEnv.fromEnvironment()), Clock.systemUTC()).anchor(runId, sinks);
        PrintWriter out = spec.commandLine().getOut();
        if (!outcome.chain().ok()) {
            out.printf("NOT ANCHORED: chain of run %s does not verify: %s%n", runId, outcome.chain());
            return 1;
        }
        out.printf(
                "run %s head seq %d %s%n",
                runId, outcome.statement().seq(), outcome.statement().headHash());
        for (Result r : outcome.results()) {
            switch (r) {
                case Result.Made m ->
                    out.printf(
                            "  %-4s anchored%s%n",
                            m.kind(),
                            switch (m.anchor()) {
                                case GitTagAnchor g -> ": tag " + g.tagName() + " in " + g.repo();
                                case TsaAnchor t -> ": " + t.tsaUrl() + " genTime " + t.genTime();
                            });
                case Result.Pending p -> out.printf("  %-4s PENDING: %s%n", p.kind(), p.reason());
            }
        }
        return 0;
    }
}
