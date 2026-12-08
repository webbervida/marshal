package dev.marshal.demo;

import dev.marshal.host.DatabaseEnv;
import dev.marshal.store.JdbcEventLog;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** Export a finished run (events + review packets) as a portable recording for `marshal demo`. */
@Command(name = "export", description = "Export a run as a portable recording (chain must verify).")
public final class ExportCommand implements Callable<Integer> {

    @Option(names = "--run", required = true)
    String run;

    @Option(names = "--runs-dir", defaultValue = "runs")
    Path runsDir;

    @Option(names = "--out", required = true)
    Path out;

    @Override
    public Integer call() {
        Recording.export(new JdbcEventLog(DatabaseEnv.fromEnvironment()), run, runsDir.resolve(run), out);
        System.out.println("exported " + run + " to " + out);
        return 0;
    }
}
