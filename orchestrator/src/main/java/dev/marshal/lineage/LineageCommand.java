package dev.marshal.lineage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import dev.marshal.host.DatabaseEnv;
import dev.marshal.sandbox.DockerSandbox;
import dev.marshal.sandbox.ExecResult;
import dev.marshal.store.JdbcEventLog;
import dev.marshal.util.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** `marshal lineage --run R --req REQ-007`: from ticket criterion to signed approval, for one requirement. */
@Command(name = "lineage", description = "Trace one requirement through tasks, commits, tests, gates and approvals.")
public final class LineageCommand implements Callable<Integer> {

    @Option(names = "--run", required = true)
    String run;

    @Option(names = "--req", required = true)
    String req;

    @Option(names = "--runs-dir", defaultValue = "runs")
    Path runsDir;

    @Override
    public Integer call() throws Exception {
        Path runDir = runsDir.resolve(run);
        Path tmp = Files.createTempDirectory("marshal-lineage-");
        git(
                tmp,
                "clone",
                "-q",
                runDir.resolve("workspace.bundle").toAbsolutePath().toString(),
                tmp.resolve("ws").toString());
        ObjectMapper yaml = new ObjectMapper(new YAMLFactory());
        JsonNode spec = yaml.readTree(show(tmp.resolve("ws"), "spec/spec.yaml"));
        JsonNode tasks = yaml.readTree(show(tmp.resolve("ws"), "plan/tasks.yaml"));
        JsonNode lock = Json.MAPPER.readTree(Files.readString(runDir.resolve("contract.lock.json")));
        var events = new JdbcEventLog(DatabaseEnv.fromEnvironment()).read(run);
        System.out.println("Lineage of " + req + " in run " + run + ":");
        System.out.print(Lineage.render(Lineage.forReq(req, events, spec, tasks, lock)));
        return 0;
    }

    private static String show(Path repo, String file) {
        return git(repo, "show", "HEAD:" + file);
    }

    private static String git(Path dir, String... args) {
        List<String> cmd =
                new java.util.ArrayList<>(List.of("git", "-C", dir.toString(), "-c", "core.hooksPath=/dev/null"));
        cmd.addAll(List.of(args));
        ExecResult r = DockerSandbox.run(cmd, new byte[0], Duration.ofMinutes(1));
        if (!r.ok()) {
            throw new IllegalStateException("git " + String.join(" ", args) + ": " + r.stderr());
        }
        return r.stdout();
    }
}
