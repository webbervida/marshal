package dev.marshal.demo;

import dev.marshal.sandbox.DockerSandbox;
import dev.marshal.sandbox.ExecResult;
import dev.marshal.util.Hashing;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Freeze a finished run's workspace as a golden base for brownfield scenarios, optionally applying a
 * disclosed "legacy patch" as a separate, disclosed commit. Output: a git bundle that
 * `marshal run --base` starts from.
 */
@Command(
        name = "golden",
        description = "Freeze a run's workspace (+ optional disclosed legacy patch) as a brownfield base.")
public final class GoldenCommand implements Callable<Integer> {

    @Option(names = "--from-run", required = true)
    String fromRun;

    @Option(names = "--runs-dir", defaultValue = "runs")
    Path runsDir;

    @Option(
            names = "--legacy-patch",
            description =
                    "legacy patch applied as its own commit (disclosed; its first '# ' line names the change and its author)")
    Path legacyPatch;

    @Option(names = "--out", required = true, description = "output bundle path")
    Path out;

    @Override
    public Integer call() throws Exception {
        Path source = runsDir.resolve(fromRun).resolve("workspace.bundle").toAbsolutePath();
        if (!Files.exists(source)) {
            throw new IllegalStateException("no workspace bundle for run " + fromRun + " at " + source);
        }
        Path tmp = Files.createTempDirectory("marshal-golden-");
        Path repo = tmp.resolve("repo");
        git(tmp, "clone", "-q", source.toString(), repo.toString());
        git(repo, "checkout", "-q", "-B", "main", "origin/main");
        if (legacyPatch != null) {
            git(repo, "apply", "--index", legacyPatch.toAbsolutePath().toString());
            git(
                    repo,
                    "commit",
                    "-q",
                    "-m",
                    "legacy patch (disclosed; authorship in the patch header): "
                            + Files.readString(legacyPatch)
                                    .lines()
                                    .filter(l -> l.startsWith("# "))
                                    .findFirst()
                                    .orElse("brownfield setup"));
        }
        // spec/, plan/ and review/ are one ticket's working files; the next phase must not start from them.
        git(repo, "rm", "-r", "-q", "--ignore-unmatch", "spec", "plan", "review");
        if (!git(repo, "status", "--porcelain").isBlank()) {
            git(
                    repo,
                    "commit",
                    "-q",
                    "-m",
                    "clear per-ticket working files (spec/, plan/, review/): the next phase starts from code, docs"
                            + " and ADRs only");
        }
        Files.createDirectories(out.toAbsolutePath().getParent());
        git(repo, "bundle", "create", out.toAbsolutePath().toString(), "main");
        System.out.println("golden base " + out + " sha256=" + Hashing.sha256(Files.readAllBytes(out)) + " head="
                + git(repo, "rev-parse", "HEAD").strip());
        return 0;
    }

    private static String git(Path dir, String... args) {
        List<String> cmd = new ArrayList<>(List.of(
                "git",
                "-C",
                dir.toString(),
                "-c",
                "core.hooksPath=/dev/null",
                "-c",
                "core.fsmonitor=false",
                "-c",
                "user.name=marshal-golden",
                "-c",
                "user.email=golden@marshal.local"));
        cmd.addAll(List.of(args));
        ExecResult r = DockerSandbox.run(cmd, new byte[0], Duration.ofMinutes(2));
        if (!r.ok()) {
            throw new IllegalStateException("git " + String.join(" ", args) + ": " + r.stderr());
        }
        return r.stdout();
    }
}
