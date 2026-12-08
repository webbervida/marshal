package dev.marshal.run;

import dev.marshal.sandbox.DockerSandbox;
import dev.marshal.sandbox.ExecResult;
import dev.marshal.sandbox.SandboxManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The run's main workspace and its attempt sandboxes.
 *
 * <p>Single writer: only the orchestrator changes the main workspace, by applying an attempt's patch
 * after the attempt passed its checks. Every agent attempt and every verifier works in its own
 * disposable sandbox cloned from the main workspace, so parallel nodes never see each other's
 * partial work, and compensating an attempt is simply discarding its sandbox. The main workspace's
 * git history is exported after each commit, so a lost container is rebuilt from the bundle.
 */
public final class Workspace {

    private static final Duration GIT = Duration.ofMinutes(2);
    private static final List<String> GIT_SAFE = List.of(
            "git",
            "-c",
            "core.hooksPath=/dev/null",
            "-c",
            "core.fsmonitor=false",
            "-c",
            "user.name=marshal-orchestrator",
            "-c",
            "user.email=orchestrator@marshal.local");

    private final SandboxManager sandboxes;
    private final String runId;
    private final Path bundle;
    private final Path scaffold;
    private final Path baseBundle;
    private DockerSandbox main;

    public Workspace(SandboxManager sandboxes, String runId, Path runDir, Path scaffold) {
        this(sandboxes, runId, runDir, scaffold, null);
    }

    /** @param baseBundle brownfield: start from this golden base (a git bundle) instead of the scaffold */
    public Workspace(SandboxManager sandboxes, String runId, Path runDir, Path scaffold, Path baseBundle) {
        this.sandboxes = sandboxes;
        this.runId = runId;
        this.bundle = runDir.resolve("workspace.bundle");
        this.scaffold = scaffold;
        this.baseBundle = baseBundle;
    }

    public String mainName() {
        return "marshal-" + runId + "-main";
    }

    /** Attach to the main workspace, recreating it from the durable bundle (or the scaffold) if needed. */
    public synchronized DockerSandbox main() {
        if (main != null) {
            return main;
        }
        String name = mainName();
        if (sandboxes.exists(name)) {
            main = new DockerSandbox(name);
            return main;
        }
        main = sandboxes.start(name);
        if (Files.exists(bundle)) {
            sandboxes.importBundle(main, bundle, "main");
        } else if (baseBundle != null) {
            sandboxes.importBundle(main, baseBundle, "main");
            git(main, "tag", "-f", "base"); // the brownfield base: PASS_TO_PASS tests, API surface, frozen paths
            sandboxes.exportBundle(main, bundle);
        } else {
            sandboxes.load(main, scaffold, List.of());
            git(main, "init", "-q", "-b", "main");
            git(main, "add", "-A");
            git(main, "commit", "-q", "-m", "seeded scaffold");
            git(main, "tag", "base");
            sandboxes.exportBundle(main, bundle);
        }
        return main;
    }

    /** Commit whatever the orchestrator placed in the main workspace (e.g. an installed contract), then export. */
    public synchronized String commitOrchestrator(String message) {
        DockerSandbox m = main();
        git(m, "add", "-A");
        git(m, "commit", "-q", "--allow-empty", "-m", message);
        sandboxes.exportBundle(m, bundle);
        return git(m, "rev-parse", "HEAD").strip();
    }

    /** A fresh sandbox holding a copy of the main workspace at its current commit, tagged {@code attempt-base}. */
    public DockerSandbox cloneForAttempt(String suffix) {
        DockerSandbox m = main();
        String name = "marshal-" + runId + "-" + suffix;
        DockerSandbox sb = sandboxes.start(name);
        sandboxes.copy(m, sb, List.of("."));
        git(sb, "tag", "-f", "attempt-base");
        return sb;
    }

    public void discard(String suffix) {
        sandboxes.remove("marshal-" + runId + "-" + suffix);
    }

    public boolean attemptExists(String suffix) {
        return sandboxes.exists("marshal-" + runId + "-" + suffix);
    }

    /**
     * The attempt's changes since {@code attempt-base}, restricted to {@code allowedPaths} and without {@code
     * deniedPaths} (git glob pathspecs). Paths outside the role's scope, or denied inside it, never reach the main
     * workspace, however they were written: a gateway write, or code the build ran in the attempt's sandbox.
     */
    public String patch(DockerSandbox attempt, List<String> allowedPaths, List<String> deniedPaths) {
        // Code the build ran could have rewritten the attempt's git configuration (an external diff driver, a
        // textconv or clean filter) to produce any patch it likes. Reset it before git reads anything there.
        ExecResult reset = attempt.exec(
                List.of(
                        "sh",
                        "-c",
                        "set -e; [ -d .git ] && [ ! -L .git ]; rm -f .git/config.worktree .git/info/attributes;"
                                + " printf '[core]\\n\\trepositoryformatversion = 0\\n\\tfilemode = true\\n"
                                + "\\tbare = false\\n' > .git/config"),
                GIT);
        if (!reset.ok()) {
            throw new IllegalStateException("attempt's git directory was tampered with: " + reset.stderr());
        }
        git(attempt, "add", "-A");
        List<String> argv = new ArrayList<>(
                List.of("diff", "--cached", "--binary", "--no-ext-diff", "--no-textconv", "attempt-base", "--"));
        allowedPaths.forEach(p -> argv.add(":(glob)" + p));
        deniedPaths.forEach(p -> argv.add(":(exclude,glob)" + p));
        return gitLarge(attempt, argv.toArray(String[]::new));
    }

    private static final java.util.regex.Pattern DIFF_HEADER =
            java.util.regex.Pattern.compile("^diff --git a/(\\S+) b/(\\S+)$");
    private static final java.util.regex.Pattern RENAME_OR_COPY =
            java.util.regex.Pattern.compile("^(?:rename|copy) (?:from|to) (\\S+)$");

    /**
     * Every path a patch touches, read from its headers. Fails closed on a header it cannot read (a quoted
     * path, a space), so a patch is never applied with a path nobody checked.
     */
    public static java.util.Set<String> patchPaths(String patch) {
        var paths = new java.util.TreeSet<String>();
        for (String line : patch.split("\n", -1)) {
            if (line.startsWith("diff --git ")) {
                var m = DIFF_HEADER.matcher(line);
                if (!m.matches()) {
                    throw new IllegalStateException("unreadable patch header: " + line);
                }
                paths.add(m.group(1));
                paths.add(m.group(2));
            } else if (line.startsWith("rename ") || line.startsWith("copy ")) {
                var m = RENAME_OR_COPY.matcher(line);
                if (m.matches()) {
                    paths.add(m.group(1));
                }
            }
        }
        return paths;
    }

    /** Apply a patch to the main workspace and commit it. Returns the new commit id. */
    public synchronized String applyAndCommit(String patch, String message) {
        DockerSandbox m = main();
        if (!patch.isBlank()) {
            ExecResult r = m.exec(
                    concat(GIT_SAFE, List.of("apply", "--index", "--whitespace=nowarn", "-")),
                    patch.getBytes(StandardCharsets.UTF_8),
                    GIT);
            if (!r.ok()) {
                throw new IllegalStateException("patch does not apply to main: " + r.stderr());
            }
        }
        git(m, "commit", "-q", "--allow-empty", "-m", message);
        String head = git(m, "rev-parse", "HEAD").strip();
        sandboxes.exportBundle(m, bundle);
        return head;
    }

    /** Write a file into the main workspace as the orchestrator (e.g. review/diff.patch) without committing. */
    public void writeFile(DockerSandbox sb, String path, String content) {
        ExecResult r = sb.exec(
                List.of("sh", "-c", "mkdir -p \"$(dirname \"$1\")\" && cat > \"$1\"", "sh", path),
                content.getBytes(StandardCharsets.UTF_8),
                GIT);
        if (!r.ok()) {
            throw new IllegalStateException("write failed: " + r.stderr());
        }
    }

    public String read(DockerSandbox sb, String path) {
        ExecResult r = sb.exec(List.of("cat", "--", path), GIT);
        return r.ok() ? r.stdout() : null;
    }

    public String diffFromBase() {
        return gitLarge(main(), "diff", "base", "HEAD", "--", ".", ":(exclude)review/**");
    }

    /** git with unbounded, binary-safe output (patches and diffs can exceed the text cap). */
    public static String gitLarge(DockerSandbox sb, String... args) {
        ExecResult r = sb.execBytes(concat(GIT_SAFE, List.of(args)), GIT);
        if (!r.ok()) {
            throw new IllegalStateException("git " + String.join(" ", args) + " failed: " + r.stderr());
        }
        return r.stdout();
    }

    /** git grep: exit status 1 means "no matches", which is not an error. */
    public static String gitGrep(DockerSandbox sb, String... args) {
        List<String> argv = new ArrayList<>(List.of("grep"));
        argv.addAll(List.of(args));
        ExecResult r = sb.exec(concat(GIT_SAFE, argv), GIT);
        if (r.exitCode() == 1 && !r.timedOut()) {
            return "";
        }
        if (!r.ok()) {
            throw new IllegalStateException("git grep failed: " + r.stderr());
        }
        return r.stdout();
    }

    public static String git(DockerSandbox sb, String... args) {
        ExecResult r = sb.exec(concat(GIT_SAFE, List.of(args)), GIT);
        if (!r.ok()) {
            throw new IllegalStateException("git " + String.join(" ", args) + " failed: " + r.stderr());
        }
        return r.stdout();
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }
}
