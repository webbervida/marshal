package dev.marshal.gateway;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * SEC-02 / SEC-03: which workspace paths an agent may read or write.
 *
 * <p>Paths are workspace-relative, restricted to a conservative character set, and may not contain
 * {@code ..}. Symlink escapes are checked separately against the sandbox's own view of the
 * filesystem (see {@link Gateway}). Write denials cover everything that could change how the code
 * is verified: build config, CI, git internals, the frozen contract, policy, and JUnit/ArchUnit
 * configuration that could silently swallow failures.
 */
public final class PathPolicy {

    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._/@+\\-]{1,240}");

    /** Glob patterns (workspace-relative) agents may never write. Order is irrelevant. */
    public static final List<String> DENY_WRITE = List.of(
            ".git",
            ".git/**",
            "**/.git/**",
            ".mvn/**",
            "mvnw",
            "mvnw.cmd",
            "pom.xml",
            "**/pom.xml",
            "Dockerfile",
            "**/Dockerfile",
            ".gitignore",
            "**/.gitignore",
            ".gitattributes",
            "**/.gitattributes",
            ".github/**",
            "policy/**",
            "contract/**",
            "**/contract/**",
            "**/META-INF/services/org.junit*",
            "**/junit-platform.properties",
            "**/archunit.properties",
            "src/test/java/app/shortlink/arch/**",
            // the scaffold's baseline tests: not in the contract lock, so nothing else would notice them weakened
            "src/test/java/app/shortlink/common/**",
            // released designs, archived by the orchestrator at release readiness; history is never rewritten
            "docs/design/history/**",
            "target/**");

    /**
     * Write allow-lists per role (the autonomy matrix, path dimension). A write must match the role's
     * allow-list AND no deny rule. The frozen contract is writable only by the test author, and only
     * before the freeze.
     */
    public static final Map<String, List<String>> ROLE_WRITES = Map.of(
            "implementer", List.of("src/main/**", "src/test/**"),
            "analyst", List.of("spec/**"),
            "architect", List.of("docs/design/**", "docs/adr/**", "api/**"),
            "planner", List.of("plan/**"),
            "test-author", List.of("src/test/java/app/shortlink/contract/**"),
            "writer", List.of("README.md", "docs/**"),
            "reviewer", List.of("review/**", "src/test/java/app/shortlink/review/**"),
            // single-agent brownfield baseline: what the implementer and the writer may write, together
            "solo", List.of("src/main/**", "src/test/**", "README.md", "docs/**"));

    /**
     * Extra write denials by role, inside that role's allow-list. The reviewer's reproducing tests are the proof of
     * its findings: only the reviewer writes them, so an implementer cannot delete or weaken a proven finding. The
     * writer documents the change but never edits the design or the ADRs the person approved at H2.
     */
    public static final Map<String, List<String>> ROLE_DENIES = Map.of(
            "implementer", List.of("src/test/java/app/shortlink/review/**"),
            "solo", List.of("src/test/java/app/shortlink/review/**"),
            "writer", List.of("docs/design/**", "docs/adr/**"));

    /** Reads are denied only for git internals and build output (noise, not secrets: secrets never enter). */
    public static final List<String> DENY_READ = List.of(".git", ".git/**", "**/.git/**");

    private final List<PathMatcher> denyWrite;
    private final List<String> denyWriteGlobs;
    private final int ticketDenyCount;
    private final List<PathMatcher> denyRead;
    private final List<PathMatcher> allowWrite;
    private final String role;

    /**
     * @param contractFrozen when false (test-author before the freeze), the contract deny rule is
     *     lifted for that role only
     */
    public PathPolicy(String role, boolean contractFrozen) {
        this(role, contractFrozen, List.of());
    }

    /**
     * @param ticketDenies extra write denials from the ticket's constraints (e.g. {@code src/main/**} for a
     *     tests-and-docs-only change, or every pre-existing test file for a behaviour-preserving refactor)
     */
    public PathPolicy(String role, boolean contractFrozen, List<String> ticketDenies) {
        this.role = role;
        List<String> all = new java.util.ArrayList<>(DENY_WRITE.stream()
                .filter(g -> contractFrozen || !"test-author".equals(role) || !g.contains("contract"))
                .toList());
        all.addAll(ROLE_DENIES.getOrDefault(role, List.of()));
        all.addAll(ticketDenies);
        this.denyWriteGlobs = List.copyOf(all);
        this.ticketDenyCount = ticketDenies.size();
        this.denyWrite = denyWriteGlobs.stream().map(PathPolicy::glob).toList();
        this.denyRead = DENY_READ.stream().map(PathPolicy::glob).toList();
        this.allowWrite = ROLE_WRITES.getOrDefault(role, List.of()).stream()
                .map(PathPolicy::glob)
                .toList();
    }

    /**
     * The write denials that hold for {@code role} whatever the run: used to filter an attempt's patch, so a
     * protected file changed by any route other than a gateway write (a test or build plugin run by the build
     * tool, for example) still never reaches the main workspace. The contract is excluded for the test author,
     * who writes it before the freeze (the freeze is enforced by the contract lock).
     */
    public static List<String> patchExcludes(String role) {
        List<String> all = new java.util.ArrayList<>(DENY_WRITE.stream()
                .filter(g -> !"test-author".equals(role) || !g.contains("contract"))
                .toList());
        all.addAll(ROLE_DENIES.getOrDefault(role, List.of()));
        return List.copyOf(all);
    }

    /**
     * Second check on an attempt's patch, in the orchestrator and independent of git: every path it touches must
     * be writable by the role and not excluded. Returns the paths that are not.
     */
    public static List<String> patchViolations(String role, java.util.Collection<String> paths) {
        List<PathMatcher> allow = ROLE_WRITES.getOrDefault(role, List.of()).stream()
                .map(PathPolicy::glob)
                .toList();
        List<PathMatcher> deny =
                patchExcludes(role).stream().map(PathPolicy::glob).toList();
        return paths.stream()
                .filter(p -> {
                    Path path = Path.of(p);
                    return p.contains("..")
                            || p.startsWith("/")
                            || allow.stream().noneMatch(m -> m.matches(path))
                            || deny.stream().anyMatch(m -> m.matches(path));
                })
                .toList();
    }

    private static PathMatcher glob(String g) {
        return FileSystems.getDefault().getPathMatcher("glob:" + g);
    }

    /** Validate syntax only. Returns the normalized relative path or throws {@link PolicyException}. */
    public String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new PolicyException("SEC-02", "path is required");
        }
        String p = raw.strip();
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        if (p.startsWith("/")) {
            throw new PolicyException("SEC-02", "absolute paths are not allowed; use a workspace-relative path");
        }
        if (!SAFE.matcher(p).matches()) {
            throw new PolicyException("SEC-02", "path contains characters outside [A-Za-z0-9._/@+-]");
        }
        for (String part : p.split("/", 0)) {
            if (part.equals("..") || part.isEmpty()) {
                throw new PolicyException("SEC-02", "path segments may not be empty or '..'");
            }
        }
        if (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    public Verdict checkWrite(String normalized) {
        Path path = Path.of(normalized);
        for (int i = 0; i < denyWrite.size(); i++) {
            if (denyWrite.get(i).matches(path)) {
                String rule = i < denyWriteGlobs.size() - ticketDenyCount ? "SEC-03" : "CHG-07";
                return Verdict.deny(
                        rule,
                        "writes to '" + normalized + "' are denied (" + denyWriteGlobs.get(i)
                                + "): build config, verification config, the frozen contract and policy are outside agent scope");
            }
        }
        if (allowWrite.stream().noneMatch(m -> m.matches(path))) {
            return Verdict.deny(
                    "AUT-02", "role '" + role + "' may write only " + ROLE_WRITES.getOrDefault(role, List.of()));
        }
        return Verdict.allow();
    }

    public Verdict checkRead(String normalized) {
        Path path = Path.of(normalized);
        for (int i = 0; i < denyRead.size(); i++) {
            if (denyRead.get(i).matches(path)) {
                return Verdict.deny("SEC-03", "reads of '" + normalized + "' are denied");
            }
        }
        return Verdict.allow();
    }
}
