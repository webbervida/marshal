package dev.marshal.anchor;

import dev.marshal.anchor.AnchorReport.Finding;
import dev.marshal.host.DatabaseEnv;
import dev.marshal.store.EventLog;
import dev.marshal.store.JdbcEventLog;
import dev.marshal.store.VerifyReport;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * {@code marshal verify}: recompute a run's chain and, with {@code --anchors}, check it against
 * every external anchor. Exit codes: 0 intact; 1 any integrity failure (broken chain, anchor
 * mismatch, forged anchor). A mismatch means the run must be treated as STOPPED_SAFE.
 */
@Command(
        name = "verify",
        mixinStandardHelpOptions = true,
        description = "Verify a run's hash chain, and optionally its external anchors.")
public final class VerifyCommand implements Callable<Integer> {

    @Spec
    CommandSpec spec;

    @Mixin
    AnchorLocations locations;

    @Option(names = "--run", required = true, description = "run id")
    String runId;

    @Option(names = "--anchors", description = "also check git and TSA anchors")
    boolean anchors;

    @Option(
            names = "--git-allowed-signers",
            defaultValue = "${env:MARSHAL_ANCHOR_SIGNERS}",
            description = "allowed_signers for anchor tags (default: env MARSHAL_ANCHOR_SIGNERS)")
    Path gitSigners;

    @Option(names = "--bundle", description = "also export an offline verification bundle to this new directory")
    Path bundle;

    @Override
    public Integer call() {
        if (bundle != null && !anchors) {
            throw new ParameterException(spec.commandLine(), "--bundle requires --anchors");
        }
        PrintWriter out = spec.commandLine().getOut();
        EventLog log = new JdbcEventLog(DatabaseEnv.fromEnvironment());
        if (!anchors) {
            VerifyReport chain = log.verify(runId);
            out.printf("run %s: %s%n", runId, describe(chain));
            return chain.ok() ? 0 : 1;
        }
        GitAnchorRepo git = locations.git();
        TsaStore tsa = locations.tsa();
        AnchorReport report = new AnchorVerifier(
                        log, List.of(AnchorSource.git(git, gitSigners), AnchorSource.tsa(tsa, locations.tsaCa)))
                .verify(runId);
        out.printf("run %s: %s%n", runId, describe(report.chain()));
        for (Finding f : report.findings()) {
            out.printf(
                    "  %-4s seq %-6d %-10s %s%n",
                    f.anchor().kind(), f.anchor().statement().seq(), f.status(), f.detail());
        }
        if (report.findings().isEmpty()) {
            out.println("  no anchors found");
        }
        report.firstMismatchSeq()
                .ifPresent(seq -> out.printf(
                        "MISMATCH at seq %d: the log was rewritten after anchoring; treat the run as STOPPED_SAFE%n",
                        seq));
        out.printf("unprotected tail: %d event(s) after the last confirmed anchor%n", report.unprotectedTail());
        out.printf("verdict: %s%n", report.verdict());
        if (bundle != null) {
            OfflineBundle.export(runId, git, gitSigners, tsa, locations.tsaCa, bundle);
            out.printf("offline bundle written to %s%n", bundle);
        }
        return report.ok() ? 0 : 1;
    }

    private static String describe(VerifyReport chain) {
        return switch (chain) {
            case VerifyReport.Intact i -> "chain intact (" + i.eventsChecked() + " events)";
            case VerifyReport.Broken b ->
                "CHAIN BROKEN at seq " + b.seq() + ": " + b.reason() + " (" + b.detail() + ")";
        };
    }
}
