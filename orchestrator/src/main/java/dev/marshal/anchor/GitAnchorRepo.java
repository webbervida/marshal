package dev.marshal.anchor;

import dev.marshal.host.Proc;
import dev.marshal.host.ProcResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A git repository (bare or not) holding anchor tags. Each anchor is an annotated tag {@code
 * marshal/<runId>/<seq>}, SSH-signed, pointing at a blob of the statement, with the statement as
 * its message. Tags are never moved or replaced: creating an existing tag fails.
 *
 * <p>git always runs with hooks and fsmonitor disabled and without system or global config, so
 * nothing in the environment can execute code or change behaviour during anchoring.
 */
public final class GitAnchorRepo {
    private static final String SIGNATURE_START = "-----BEGIN SSH SIGNATURE-----";

    private final Path repo;
    private final TagPublisher publisher;

    public GitAnchorRepo(Path repo, TagPublisher publisher) {
        this.repo = repo.toAbsolutePath().normalize();
        this.publisher = Objects.requireNonNull(publisher, "publisher");
    }

    public Path path() {
        return repo;
    }

    /**
     * Creates, signs and publishes the anchor tag for {@code statement}, initialising a bare
     * repository first if none exists.
     *
     * @param signingKey a private key file, or a public key file whose private half is in ssh-agent
     */
    public GitTagAnchor create(AnchorStatement statement, Path signingKey) {
        initIfAbsent();
        String tag = GitTagAnchor.tagNameFor(statement);
        git("check-ref-format", "refs/tags/" + tag);
        byte[] message = statement.canonicalBytes();
        String blob = isolated(gitProc(List.of("hash-object", "-w", "--stdin")).withStdin(message))
                .runChecked()
                .stdoutText()
                .strip();
        git(
                "-c",
                "gpg.format=ssh",
                "-c",
                "user.signingkey=" + signingKey.toAbsolutePath(),
                "-c",
                "user.name=marshal",
                "-c",
                "user.email=marshal@localhost",
                "tag",
                "-s",
                "-m",
                new String(message, StandardCharsets.UTF_8),
                tag,
                blob);
        GitTagAnchor anchor = new GitTagAnchor(repo, tag, revParse(tag), statement);
        publisher.publish(repo, tag);
        return anchor;
    }

    /** Every anchor tag of {@code runId}, signature unchecked, ordered by seq. */
    public List<GitTagAnchor> list(String runId) {
        AnchorStatement.requireAnchorableRunId(runId);
        if (!exists()) {
            return List.of();
        }
        String refs = git("for-each-ref", "--format=%(refname:strip=2)", "refs/tags/marshal/" + runId + "/")
                .stdoutText();
        List<GitTagAnchor> anchors = new ArrayList<>();
        for (String tag : refs.lines().filter(l -> !l.isBlank()).toList()) {
            AnchorStatement s = AnchorStatement.parse(message(tag));
            if (!GitTagAnchor.tagNameFor(s).equals(tag)) {
                throw new IllegalStateException(
                        "tag " + tag + " carries a statement for another anchor: " + GitTagAnchor.tagNameFor(s));
            }
            anchors.add(new GitTagAnchor(repo, tag, revParse(tag), s));
        }
        anchors.sort((a, b) -> Long.compare(a.statement().seq(), b.statement().seq()));
        return anchors;
    }

    /**
     * Checks the tag's SSH signature with {@code git tag -v} against {@code allowedSigners}.
     *
     * @return null if valid, else git's explanation
     */
    public String signatureProblem(GitTagAnchor anchor, Path allowedSigners) {
        ProcResult r = isolated(gitProc(List.of(
                        "-c",
                        "gpg.format=ssh",
                        "-c",
                        "gpg.ssh.allowedSignersFile=" + allowedSigners.toAbsolutePath(),
                        "tag",
                        "-v",
                        anchor.tagName())))
                .run();
        return r.succeeded() ? null : (r.stderr() + r.stdoutText()).strip();
    }

    /** Writes a {@code git bundle} of the run's anchor tags; reviewers fetch and {@code tag -v} it offline. */
    public void bundle(String runId, Path file) {
        List<String> args = new ArrayList<>(
                List.of("bundle", "create", file.toAbsolutePath().toString()));
        list(runId).forEach(a -> args.add("refs/tags/" + a.tagName()));
        if (args.size() == 3) {
            throw new IllegalArgumentException("run " + runId + " has no anchor tags to bundle");
        }
        git(args.toArray(String[]::new));
    }

    private boolean exists() {
        return Files.isRegularFile(repo.resolve("HEAD")) || Files.isDirectory(repo.resolve(".git"));
    }

    private void initIfAbsent() {
        if (!exists()) {
            isolated(Proc.of("git", "init", "--quiet", "--bare", repo.toString()))
                    .runChecked();
        }
    }

    /** The tag object's message: the text between the header and the signature, without the final newline. */
    private byte[] message(String tag) {
        String raw = git("cat-file", "tag", "refs/tags/" + tag).stdoutText();
        int bodyStart = raw.indexOf("\n\n");
        int sigStart = raw.indexOf(SIGNATURE_START);
        if (bodyStart < 0 || sigStart < bodyStart) {
            throw new IllegalStateException("tag " + tag + " is not a signed annotated tag");
        }
        return raw.substring(bodyStart + 2, sigStart).strip().getBytes(StandardCharsets.UTF_8);
    }

    private String revParse(String tag) {
        return git("rev-parse", "refs/tags/" + tag).stdoutText().strip();
    }

    private ProcResult git(String... args) {
        return isolated(gitProc(List.of(args))).runChecked();
    }

    private Proc gitProc(List<String> args) {
        List<String> argv = new ArrayList<>(
                List.of("git", "-C", repo.toString(), "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false"));
        argv.addAll(args);
        return Proc.of(argv);
    }

    /** Shields git from system and user configuration and from interactive prompts. */
    private static Proc isolated(Proc proc) {
        return proc.withEnv("GIT_CONFIG_NOSYSTEM", "1")
                .withEnv("GIT_CONFIG_GLOBAL", "/dev/null")
                .withEnv("GIT_TERMINAL_PROMPT", "0");
    }
}
