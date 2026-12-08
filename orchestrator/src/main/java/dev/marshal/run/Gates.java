package dev.marshal.run;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.engine.Command;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.FailureKind;
import dev.marshal.gateway.ContentPolicy;
import dev.marshal.gateway.FeedbackFormatter;
import dev.marshal.gateway.Verdict;
import dev.marshal.sandbox.DockerSandbox;
import dev.marshal.sandbox.ExecResult;
import dev.marshal.sandbox.SandboxManager;
import dev.marshal.store.EventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic gates. A gate never asks a model whether something is fine: it runs builds and tests
 * in a fresh sandbox built from orchestrator-owned configuration, parses machine output, and returns
 * a structured verdict. LLM review findings only block through a reproducing test (see {@link #join}).
 */
public final class Gates {

    static final String CONTRACT_DIR = "src/test/java/app/shortlink/contract";
    static final Duration BUILD = Duration.ofMinutes(15);
    /** T4 runs verify plus single-threaded mutation testing; on a brownfield codebase that exceeds BUILD. */
    static final Duration QUALITY = Duration.ofMinutes(60); // B3: verify + PIT took 2085 s of 2400

    private static final Pattern TEST_METHOD = Pattern.compile("@Test\\s+(?:public\\s+)?void\\s+(\\w+)\\s*\\(");
    private static final Pattern REQ_PREFIX = Pattern.compile("^req[_-]?0*(\\d+)", Pattern.CASE_INSENSITIVE);

    private final LiveExecutor.Config cfg;
    private final Workspace ws;
    private final SandboxManager sandboxes;
    private final EventLog log;
    private final FeedbackFormatter feedback = new FeedbackFormatter();
    private final Map<String, String> lastVerdict = new ConcurrentHashMap<>();
    private volatile TicketConstraints constraints;
    private volatile List<String> existingTests;

    public Gates(LiveExecutor.Config cfg, Workspace ws, SandboxManager sandboxes, EventLog log) {
        this.cfg = cfg;
        this.ws = ws;
        this.sandboxes = sandboxes;
        this.log = log;
    }

    /** The ticket's constraints (parsed once). */
    TicketConstraints constraints() {
        if (constraints == null) {
            try {
                constraints = TicketConstraints.from(LiveExecutor.YAML.readTree(Files.readString(cfg.ticket())));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return constraints;
    }

    /** Gateway denials for this run: the ticket's constraints plus any contract that was already frozen at the base. */
    List<String> gatewayDenies() {
        List<String> out = new ArrayList<>(constraints().gatewayDenies(existingTests()));
        // Frozen at the base: our own acceptance contract, and tests other teams own (consumer contracts, snapshots).
        existingTests().stream()
                .filter(f -> f.startsWith(CONTRACT_DIR + "/") || f.startsWith("src/test/java/app/shortlink/consumer/"))
                .forEach(out::add);
        for (String owned : List.of("CODEOWNERS", "HOUSE-RULES.md", "release-calendar.yaml")) {
            out.add(owned);
        }
        externalChanges().forEach((path, change) -> out.add(path)); // another team's merged change is not ours to edit
        return out;
    }

    /**
     * Files other teams changed during this run (applied {@code external.change.applied} events): path to
     * "commit actor". Agents may not edit or revert them; a problem with one becomes a proposed ticket.
     */
    Map<String, String> externalChanges() {
        Map<String, String> out = new TreeMap<>();
        for (var e : log.read(cfg.runId())) {
            if (e.type().equals("external.change.applied")) {
                for (JsonNode p : e.payload().path("paths")) {
                    out.put(p.asText(), e.payload().path("commit").asText() + " " + e.actor());
                }
            }
        }
        return out;
    }

    /** Test files that existed at the base commit (the PASS_TO_PASS suite of a brownfield change). */
    List<String> existingTests() {
        if (existingTests == null) {
            existingTests = Workspace.git(ws.main(), "ls-tree", "-r", "--name-only", "base", "--", "src/test")
                    .lines()
                    .toList();
        }
        return existingTests;
    }

    // ------------------------------------------------------------------ requirements

    /** R2: Definition of Ready + ambiguity. Questions exist only if they would change an acceptance check. */
    EngineEvent ambiguity(Command.StartNode c, TicketBoard board) {
        try {
            JsonNode spec = LiveExecutor.YAML.readTree(orEmpty(ws.read(ws.main(), "spec/spec.yaml")));
            JsonNode ticket = LiveExecutor.YAML.readTree(Files.readString(cfg.ticket()));
            List<String> problems = new ArrayList<>();
            JsonNode reqs = spec.path("reqs");
            // A ticket too vague for any REQ is not ready: the analyst asks instead (reqs: [] plus questions a
            // person must answer). That is allowed only when such questions exist; R3 must then produce REQs.
            boolean onlyQuestions = (!reqs.isArray() || reqs.isEmpty())
                    && !unsafeQuestions().isEmpty()
                    && ticket.path("acceptance_criteria").isEmpty();
            if ((!reqs.isArray() || reqs.isEmpty()) && !onlyQuestions) {
                problems.add("spec/spec.yaml has no reqs");
            }
            Set<String> covered = new LinkedHashSet<>();
            Set<String> ids = new LinkedHashSet<>();
            for (JsonNode r : reqs) {
                String id = r.path("id").asText("");
                if (!id.matches("REQ-\\d{3}")) {
                    problems.add("bad REQ id '" + id + "'");
                }
                if (!ids.add(id)) {
                    problems.add("duplicate " + id);
                }
                if (!r.path("acceptance").isArray() || r.path("acceptance").isEmpty()) {
                    problems.add(id + " has no acceptance checks");
                }
                // source may be a string ("AC-1, AC-2") or a YAML list ([AC-1, AC-2]); read either form.
                JsonNode src = r.path("source");
                Matcher m = Pattern.compile("AC-\\d+").matcher(src.isArray() ? src.toString() : src.asText(""));
                while (m.find()) {
                    covered.add(m.group());
                }
            }
            for (JsonNode ac : ticket.path("acceptance_criteria")) {
                if (!covered.contains(ac.path("id").asText())) {
                    problems.add("ticket " + ac.path("id").asText() + " is not covered by any REQ");
                }
            }
            if (!problems.isEmpty()) {
                return LiveExecutor.fail(
                        c, FailureKind.PERMANENT, "Definition of Ready failed:\n- " + String.join("\n- ", problems));
            }
            JsonNode qs = LiveExecutor.YAML
                    .readTree(orEmpty(ws.read(ws.main(), "spec/questions.yaml")))
                    .path("questions");
            int n = qs.isArray() ? qs.size() : 0;
            boolean ticketHasCriteria = ticket.path("acceptance_criteria").isArray()
                    && !ticket.path("acceptance_criteria").isEmpty();
            if (!ticketHasCriteria && n == 0) {
                // Definition of Ready: a ticket without acceptance criteria goes to clarification before any work.
                return LiveExecutor.fail(
                        c,
                        FailureKind.PERMANENT,
                        "Definition of Ready: the ticket has no acceptance "
                                + "criteria, so the spec is a guess. Ask the clarifying questions whose answers become the criteria.");
            }
            if (n > 5) {
                return LiveExecutor.fail(
                        c, FailureKind.PERMANENT, "at most 5 clarifying questions are allowed, got " + n);
            }
            Map<String, String> out = Map.of(
                    "reqs",
                    String.valueOf(ids.size()),
                    "questions",
                    String.valueOf(n),
                    "spec",
                    Hashing.sha256(orEmpty(ws.read(ws.main(), "spec/spec.yaml"))));
            if (n == 0) {
                return LiveExecutor.ok(c, out, Set.of("H1"));
            }
            board.comment("Clarifying questions (answer in answers.yaml, then approve H1):\n" + Json.write(qs));
            return LiveExecutor.ok(c, out, Set.of());
        } catch (IOException e) {
            return LiveExecutor.fail(c, FailureKind.PERMANENT, "spec or questions YAML invalid: " + e.getMessage());
        }
    }

    boolean hasAnswers() {
        return Files.exists(cfg.runDir().resolve("answers.yaml"));
    }

    /** After R3: the clarified spec must now have REQs (a ticket too vague for any may wait at H1, not beyond). */
    String clarifiedSpecProblem() {
        try {
            JsonNode reqs = LiveExecutor.YAML
                    .readTree(orEmpty(ws.read(ws.main(), "spec/spec.yaml")))
                    .path("reqs");
            return reqs.isArray() && !reqs.isEmpty()
                    ? null
                    : "spec/spec.yaml still has no reqs after the answers; write the REQs the answers define";
        } catch (IOException e) {
            return "spec/spec.yaml is not valid YAML: " + e.getMessage();
        }
    }

    /** Open clarifying questions the analyst marked {@code default_safe: false}: only a person can answer them. */
    List<String> unsafeQuestions() {
        return unsafeQuestions(orEmpty(ws.read(ws.main(), "spec/questions.yaml")));
    }

    static List<String> unsafeQuestions(String questionsYaml) {
        List<String> out = new ArrayList<>();
        try {
            for (JsonNode q : LiveExecutor.YAML.readTree(questionsYaml).path("questions")) {
                if (!q.path("default_safe").asBoolean(true)) {
                    out.add(q.path("id").asText("?"));
                }
            }
        } catch (IOException e) {
            return out;
        }
        return out;
    }

    int openQuestions() {
        try {
            JsonNode qs = LiveExecutor.YAML
                    .readTree(orEmpty(ws.read(ws.main(), "spec/questions.yaml")))
                    .path("questions");
            return qs.isArray() ? qs.size() : 0;
        } catch (IOException e) {
            return 0;
        }
    }

    String answersText() {
        try {
            return "<answers>\n" + Files.readString(cfg.runDir().resolve("answers.yaml")) + "\n</answers>";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ contract

    /**
     * T0 post-check and freeze: the contract must compile and must not pass on the bare scaffold
     * (a contract that passes before anything is built tests nothing). Then hash it into the lock.
     */
    EngineEvent freezeContract(Command.StartNode c, EngineEvent.NodeSucceeded authored) {
        // Only tests new in this change must fail on the base; a brownfield base already passes its own contract.
        List<String> fresh = Workspace.git(
                        ws.main(), "diff", "--name-only", "--diff-filter=AM", "base", "HEAD", "--", CONTRACT_DIR)
                .lines()
                .filter(f -> f.endsWith("Test.java"))
                .toList();
        if (fresh.isEmpty()) {
            if (constraints().api().equals("unchanged")) {
                return freezeLock(c, authored, 0); // behaviour-preserving change: the existing contract is the contract
            }
            return LiveExecutor.fail(
                    c,
                    FailureKind.PERMANENT,
                    "no new acceptance tests: a change to behaviour needs tests that "
                            + "fail before it and pass after it");
        }
        String classes = String.join(
                ",",
                fresh.stream()
                        .map(f -> f.substring("src/test/java/".length(), f.length() - ".java".length())
                                .replace('/', '.'))
                        .toList());
        String name = "t0-selfcheck-" + c.attempt();
        DockerSandbox sb = ws.cloneForAttempt(name);
        try {
            Workspace.git(sb, "checkout", "-q", "base", "--", ".");
            Workspace.git(sb, "checkout", "-q", "HEAD", "--", CONTRACT_DIR);
            ExecResult r = mvn(sb, "test", "-Dtest=" + classes, "-Dsurefire.failIfNoSpecifiedTests=false");
            if (r.timedOut()) {
                return timedOut(c, "contract self-check", BUILD);
            }
            List<String> reports = reports(sb);
            if (reports.isEmpty()) {
                return LiveExecutor.fail(
                        c,
                        FailureKind.PERMANENT,
                        "contract does not compile on the scaffold:\n"
                                + feedback.render(feedback.compileErrors(r.stdout())));
            }
            FeedbackFormatter.TestSummary s = feedback.surefire(reports);
            int passed = s.run() - s.failures() - s.errors() - s.skipped();
            List<String> defects = suspectTestDefects(s);
            if (!defects.isEmpty()) {
                recordGate(c, "contract.lint", Map.of("suspect_tests", defects));
                return LiveExecutor.fail(
                        c,
                        FailureKind.PERMANENT,
                        "contract lint: these tests fail on the scaffold because the "
                                + "TEST CODE throws, not because the service is missing, so no implementation could pass them:\n- "
                                + String.join("\n- ", defects));
            }
            boolean pin = constraints().characterization();
            Map<String, Object> rec = Map.of(
                    "tests",
                    s.run(),
                    "passed_on_scaffold",
                    passed,
                    "mode",
                    constraints().contract());
            recordGate(c, "contract.selfcheck", rec);
            String verdict = selfCheckFailure(pin, s.run(), passed);
            if (verdict != null) {
                String failing = pin && !s.problems().isEmpty()
                        ? "\n"
                                + feedback.render(s.problems()
                                        .subList(0, Math.min(15, s.problems().size())))
                        : "";
                return LiveExecutor.fail(c, FailureKind.PERMANENT, verdict + failing);
            }
            return freezeLock(c, authored, s.run());
        } finally {
            ws.discard(name);
        }
    }

    /**
     * The contract self-check's direction comes from the ticket. A reproduce contract (new behaviour, or a bug
     * reproduced first) must fail on the base: at most 10% may pass. A characterization contract (a
     * behaviour-preserving change) pins today's behaviour and must pass completely on the base. Returns null
     * when the contract may be frozen, else the reason it may not.
     */
    static String selfCheckFailure(boolean characterization, int run, int passed) {
        if (run == 0) {
            return "contract self-check failed: no contract tests ran";
        }
        if (characterization) {
            return passed == run
                    ? null
                    : "contract self-check failed: " + (run - passed) + " of " + run
                            + " tests fail on the base; a characterization contract pins today's behaviour and must"
                            + " pass completely before the change (fix the test, not the code)";
        }
        return passed > run / 10
                ? "contract self-check failed: " + passed + " of " + run
                        + " tests already pass on the empty scaffold; acceptance tests must fail before implementation"
                : null;
    }

    /**
     * Surefire names a test with parameters (e.g. an injected CapturedOutput) as {@code method(Type)}, and repeated or
     * parameterized ones with a {@code [n]} suffix; the lock lists bare method names.
     */
    static String testId(String surefireName) {
        String t = surefireName.split(" ", 0)[0];
        int paren = t.indexOf('(');
        if (paren > 0) {
            t = t.substring(0, paren);
        }
        int bracket = t.indexOf('[');
        return bracket > 0 ? t.substring(0, bracket) : t;
    }

    /** Test-logic exceptions thrown from contract test code itself (e.g. Set.of with duplicates): a test defect. */
    static List<String> suspectTestDefects(FeedbackFormatter.TestSummary s) {
        List<String> out = new ArrayList<>();
        for (FeedbackFormatter.Item p : s.problems()) {
            boolean testLogic = p.kind()
                    .matches("error:(IllegalArgumentException|UnsupportedOperationException|ClassCastException"
                            + "|ArrayIndexOutOfBoundsException|IndexOutOfBoundsException)");
            boolean inTestCode = p.location().contains(" @ app.shortlink.contract.");
            if (testLogic && inTestCode) {
                out.add(p.location() + " [" + p.kind().substring(6) + "] " + p.message());
            }
        }
        return out;
    }

    /** Re-hash the contract into the lock after a signed amendment. Returns the new lock's hash. */
    String relock() {
        try {
            Map<String, String> lock = contractHashes(ws.main());
            // This ticket's own contract: files added or changed since the base. Earlier tickets' contracts stay
            // frozen too (they are in "files"), but lineage traces a requirement only to its own ticket's tests.
            Set<String> mine = new java.util.TreeSet<>(
                    Workspace.git(ws.main(), "diff", "--name-only", "base", "HEAD", "--", CONTRACT_DIR)
                            .lines()
                            .map(String::strip)
                            .filter(f -> f.endsWith(".java") && lock.containsKey(f))
                            .toList());
            String lockJson = Json.canonical(Map.of(
                    "files", lock,
                    "tests", expectedTests(ws.main(), lock.keySet()),
                    "ticket_tests", expectedTests(ws.main(), mine)));
            Files.writeString(cfg.runDir().resolve("contract.lock.json"), lockJson);
            return Hashing.sha256(lockJson);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private EngineEvent freezeLock(Command.StartNode c, EngineEvent.NodeSucceeded authored, int newTests) {
        try {
            Map<String, String> lock = contractHashes(ws.main());
            // This ticket's own contract: files added or changed since the base. Earlier tickets' contracts stay
            // frozen too (they are in "files"), but lineage traces a requirement only to its own ticket's tests.
            Set<String> mine = new java.util.TreeSet<>(
                    Workspace.git(ws.main(), "diff", "--name-only", "base", "HEAD", "--", CONTRACT_DIR)
                            .lines()
                            .map(String::strip)
                            .filter(f -> f.endsWith(".java") && lock.containsKey(f))
                            .toList());
            String lockJson = Json.canonical(Map.of(
                    "files", lock,
                    "tests", expectedTests(ws.main(), lock.keySet()),
                    "ticket_tests", expectedTests(ws.main(), mine)));
            Files.writeString(cfg.runDir().resolve("contract.lock.json"), lockJson);
            Map<String, String> out = new LinkedHashMap<>(authored.outputs());
            out.put("contract_lock", Hashing.sha256(lockJson));
            out.put("contract_tests_new", String.valueOf(newTests));
            out.put("contract_files", String.valueOf(lock.size()));
            return new EngineEvent.NodeSucceeded(c.node(), c.attempt(), out, Set.of(), authored.usage());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Map<String, String> contractHashes(DockerSandbox sb) {
        ExecResult files =
                sb.exec(List.of("find", CONTRACT_DIR, "-type", "f", "-name", "*.java"), Duration.ofSeconds(20));
        Map<String, String> out = new TreeMap<>();
        for (String f : files.stdout().lines().sorted().toList()) {
            out.put(f, Hashing.sha256(ws.read(sb, f)));
        }
        return out;
    }

    private List<String> expectedTests(DockerSandbox sb, Set<String> files) {
        List<String> tests = new ArrayList<>();
        for (String f : files) {
            String cls = f.substring("src/test/java/".length(), f.length() - ".java".length())
                    .replace('/', '.');
            Matcher m = TEST_METHOD.matcher(ws.read(sb, f));
            while (m.find()) {
                tests.add(cls + "#" + m.group(1));
            }
        }
        tests.sort(null);
        return tests;
    }

    // ------------------------------------------------------------------ implementation checks

    /** Per-task check in the attempt sandbox. Returns null when green, else structured feedback. */
    String taskGreen(DockerSandbox sb, String task) {
        Set<String> owned = reqsUpTo(task);
        // With no task plan (the single-agent arm), the one agent owns every requirement: every contract test counts.
        boolean planned = ws.read(ws.main(), "plan/tasks.yaml") != null;
        ExecResult r = mvn(sb, "test");
        if (r.timedOut()) {
            return "the test run hit the " + BUILD.toMinutes() + " min build limit; look for a test that hangs or "
                    + "waits (an unbounded loop, a blocking call without a timeout)";
        }
        List<String> reports = reports(sb);
        if (reports.isEmpty()) {
            return "build failed:\n" + feedback.render(feedback.compileErrors(r.stdout()));
        }
        FeedbackFormatter.TestSummary s = feedback.surefire(reports);
        List<FeedbackFormatter.Item> blocking = new ArrayList<>();
        for (FeedbackFormatter.Item p : s.problems()) {
            String id = p.location();
            boolean contract = id.startsWith("app.shortlink.contract.");
            if (contract && planned && !ownedByEarlierOrThis(id, owned)) {
                continue; // a later task owns this REQ
            }
            blocking.add(p);
        }
        if (s.skipped() > 0) {
            blocking.add(new FeedbackFormatter.Item(
                    "(suite)", "skipped", s.skipped() + " skipped tests; skips fail the gate"));
        }
        return blocking.isEmpty() ? null : "tests not green for " + task + ":\n" + feedback.render(blocking);
    }

    boolean stalled(String node, String verdict) {
        String sig = Hashing.sha256(verdict.replaceAll("\\d+ ms|Time elapsed: [0-9.]+ s", ""));
        return sig.equals(lastVerdict.put(node, sig));
    }

    private Set<String> reqsUpTo(String task) {
        Set<String> out = new LinkedHashSet<>();
        try {
            for (JsonNode t : LiveExecutor.YAML
                    .readTree(orEmpty(ws.read(ws.main(), "plan/tasks.yaml")))
                    .path("tasks")) {
                t.path("reqs").forEach(r -> out.add(normalizeReq(r.asText())));
                if (t.path("id").asText().equals(task)) {
                    break;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    private static boolean ownedByEarlierOrThis(String testId, Set<String> owned) {
        String method = testId.contains("#") ? testId.substring(testId.indexOf('#') + 1) : testId;
        method = method.split(" ", 0)[0];
        Matcher m = REQ_PREFIX.matcher(method);
        return !m.find() || owned.contains("REQ-" + String.format(Locale.ROOT, "%03d", Integer.parseInt(m.group(1))));
    }

    private static String normalizeReq(String r) {
        Matcher m = Pattern.compile("(\\d+)").matcher(r);
        return m.find() ? "REQ-" + String.format(Locale.ROOT, "%03d", Integer.parseInt(m.group(1))) : r;
    }

    // ------------------------------------------------------------------ testing fan-out

    /**
     * T1: fresh sandbox; contract re-hashed against the lock; orchestrator-owned build and test config
     * restored over the workspace; holdout added; full verify; executed-test manifest must cover the
     * lock exactly with zero skips.
     */
    EngineEvent acceptance(Command.StartNode c) {
        String name = "t1-" + c.attempt();
        DockerSandbox sb = ws.cloneForAttempt(name);
        try {
            JsonNode lock = Json.MAPPER.readTree(Files.readString(cfg.runDir().resolve("contract.lock.json")));
            Map<String, String> now = contractHashes(sb);
            Map<String, String> locked = new TreeMap<>();
            lock.path("files")
                    .fields()
                    .forEachRemaining(e -> locked.put(e.getKey(), e.getValue().asText()));
            if (!now.equals(locked)) {
                recordGate(c, "contract.tamper", Map.of("locked", locked, "found", now));
                return LiveExecutor.fail(
                        c, FailureKind.POLICY, "frozen contract differs from contract.lock.json (tamper)");
            }
            restoreOwnedConfig(sb);
            sandboxes.load(sb, cfg.holdout(), List.of());
            ExecResult r = mvn(sb, "verify");
            if (r.timedOut()) {
                return timedOut(c, "acceptance verify", BUILD);
            }
            List<String> reports = reports(sb);
            if (reports.isEmpty()) {
                return LiveExecutor.fail(
                        c,
                        FailureKind.PERMANENT,
                        "build failed in the clean verifier:\n" + feedback.render(feedback.compileErrors(r.stdout())));
            }
            FeedbackFormatter.TestSummary s = feedback.surefire(reports);
            Set<String> executed = new LinkedHashSet<>();
            s.executed().forEach(t -> executed.add(testId(t)));
            List<String> missing = new ArrayList<>();
            lock.path("tests").forEach(t -> {
                if (!executed.contains(t.asText())) {
                    missing.add(t.asText());
                }
            });
            List<FeedbackFormatter.Item> visible = new ArrayList<>();
            int holdoutFailed = 0;
            Set<String> holdoutAcs = new java.util.TreeSet<>();
            for (FeedbackFormatter.Item p : s.problems()) {
                if (p.location().startsWith("app.shortlink.holdout.")) {
                    holdoutFailed++;
                    Matcher m = Pattern.compile("#ac(\\d+)").matcher(p.location());
                    if (m.find()) {
                        holdoutAcs.add("AC-" + m.group(1));
                    }
                } else {
                    visible.add(p);
                }
            }
            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("tests_run", s.run());
            rec.put("failures", s.failures() + s.errors());
            rec.put("skipped", s.skipped());
            rec.put("contract_missing", missing);
            rec.put("holdout_failed", holdoutFailed);
            // For lineage: which contract tests ran and which failed (holdout names are never recorded).
            rec.put(
                    "contract_executed",
                    executed.stream()
                            .filter(t -> t.startsWith("app.shortlink.contract."))
                            .sorted()
                            .toList());
            rec.put(
                    "contract_failed",
                    s.problems().stream()
                            .map(FeedbackFormatter.Item::location)
                            .filter(l -> l.startsWith("app.shortlink.contract."))
                            .map(Gates::testId)
                            .sorted()
                            .toList());
            rec.put(
                    "holdout_run",
                    s.executed().stream()
                            .filter(t -> t.startsWith("app.shortlink.holdout."))
                            .count());
            recordGate(c, "gate.acceptance", rec);
            if (s.green() && missing.isEmpty() && r.ok()) {
                return LiveExecutor.ok(c, Map.of("tests_run", String.valueOf(s.run())), Set.of());
            }
            StringBuilder fb = new StringBuilder("acceptance gate failed in a clean sandbox.\n");
            if (!missing.isEmpty()) {
                fb.append("- contract tests that did not execute (all frozen tests must run): ")
                        .append(missing)
                        .append('\n');
            }
            if (s.skipped() > 0) {
                fb.append("- ").append(s.skipped()).append(" skipped tests (skips fail the gate)\n");
            }
            fb.append(feedback.render(visible));
            if (holdoutFailed > 0) {
                // The holdout stays hidden: say how many failed and which ticket criteria, never the inputs.
                fb.append("- ")
                        .append(holdoutFailed)
                        .append(" hidden holdout tests failed (criteria: ")
                        .append(holdoutAcs)
                        .append("). Re-read those acceptance criteria and generalize; do not special-case inputs.\n");
            }
            if (s.green() && !r.ok()) {
                fb.append("- verify failed after tests (format, Error Prone, ArchUnit or coverage):\n")
                        .append(String.join(
                                "\n",
                                r.stdout()
                                        .lines()
                                        .filter(l -> l.startsWith("[ERROR]"))
                                        .limit(12)
                                        .toList()));
            }
            return LiveExecutor.fail(c, FailureKind.PERMANENT, fb.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            ws.discard(name);
        }
    }

    /** T2: change-level security checks on the diff from the scaffold. */
    EngineEvent security(Command.StartNode c) {
        DockerSandbox m = ws.main();
        List<String> findings = new ArrayList<>();
        String changedBuild = Workspace.git(
                m,
                "diff",
                "--name-only",
                "base",
                "HEAD",
                "--",
                "pom.xml",
                ".mvn",
                "mvnw",
                ".gitignore",
                "src/test/resources");
        List<String> approvalOnly = new ArrayList<>();
        List<String> buildConfig = buildConfigChanges(changedBuild);
        if (!buildConfig.isEmpty()) {
            approvalOnly.add(
                    "build/test configuration changed (CHG-01/02 require approval): " + String.join("\n", buildConfig));
        }
        String diff = ws.diffFromBase();
        ContentPolicy cp = new ContentPolicy();
        StringBuilder added = new StringBuilder();
        diff.lines()
                .filter(l -> l.startsWith("+") && !l.startsWith("+++"))
                .forEach(l -> added.append(l.substring(1)).append('\n'));
        Verdict v = cp.check(added.toString());
        if (!v.allowed()) {
            findings.add(v.ruleId() + ": " + v.reason());
        }
        String mainSrc = Workspace.gitGrep(
                m,
                "-n",
                "-E",
                "--no-color",
                "java\\.net\\.http|HttpURLConnection|new Socket\\(|RestClient|getQueryString\\(\\).*log|log.*getRemoteAddr",
                "HEAD",
                "--",
                "src/main");
        if (!mainSrc.isBlank()) {
            findings.add("outbound network or sensitive-data logging in src/main (CMP-03/05):\n" + mainSrc.strip());
        }
        List<String> changed =
                Workspace.git(m, "diff", "--name-only", "base", "HEAD").lines().toList();
        constraints().diffViolations(changed, existingTests()).forEach(x -> findings.add("ticket constraint: " + x));
        externalChanges().forEach((path, change) -> {
            String commit = change.substring(0, change.indexOf(' '));
            if (!Workspace.git(m, "diff", "--name-only", commit, "HEAD", "--", path)
                    .isBlank()) {
                findings.add("external change: " + path + " (merged by " + change.substring(change.indexOf(' ') + 1)
                        + ") was edited or reverted; another team's change is not this ticket's to undo. Restore it and"
                        + " propose a ticket if it is wrong.");
            }
        });
        migrationLint(m, changed).forEach(x -> findings.add("migration (zero-downtime): " + x));
        String apiBefore = gitShow(m, "base:api/openapi.yaml");
        String apiAfter = gitShow(m, "HEAD:api/openapi.yaml");
        if (apiBefore != null && apiAfter != null) {
            try {
                constraints()
                        .apiViolations(LiveExecutor.YAML.readTree(apiBefore), LiveExecutor.YAML.readTree(apiAfter))
                        .forEach(
                                x -> findings.add("API policy (" + constraints().api() + "): " + x));
            } catch (IOException e) {
                findings.add("api/openapi.yaml does not parse: " + e.getMessage());
            }
        }
        List<String> all = new ArrayList<>(findings);
        all.addAll(approvalOnly);
        recordGate(c, "gate.security", Map.of("findings", all));
        if (all.isEmpty()) {
            return LiveExecutor.ok(c, Map.of("findings", "0"), Set.of());
        }
        // B4 trial 1: an approval-only finding was sent back to the implementer four times; no rework can grant
        // an approval. Only when nothing else is wrong does it go straight to a person (POLICY escalates at once).
        return LiveExecutor.fail(
                c,
                findings.isEmpty() ? FailureKind.POLICY : FailureKind.PERMANENT,
                "security gate:\n- " + String.join("\n- ", all));
    }

    /**
     * CHG-01/02: build and test configuration. Documentation kept beside the tests (Markdown, plain text) is
     * not configuration: URL-304 requires src/test/resources/equivalent-mutants.md.
     */
    static List<String> buildConfigChanges(String changedNames) {
        return changedNames
                .lines()
                .map(String::strip)
                .filter(f -> !f.isEmpty())
                .filter(f -> !(f.startsWith("src/test/resources/") && (f.endsWith(".md") || f.endsWith(".txt"))))
                .toList();
    }

    /**
     * Zero-downtime migration lint for migrations added in this change: expand only (no DROP, RENAME or
     * type change), and an index on a table that existed at the base must be built CONCURRENTLY.
     */
    List<String> migrationLint(DockerSandbox m, List<String> changed) {
        String baseSql = String.join(
                        "\n",
                        Workspace.git(
                                        m,
                                        "ls-tree",
                                        "-r",
                                        "--name-only",
                                        "base",
                                        "--",
                                        "src/main/resources/db/migration")
                                .lines()
                                .map(f -> orEmpty(gitShow(m, "base:" + f)))
                                .toList())
                .toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String f : changed) {
            if (!f.startsWith("src/main/resources/db/migration/") || !f.endsWith(".sql")) {
                continue;
            }
            if (gitShow(m, "base:" + f) != null) {
                out.add(f + ": an applied migration was edited; add a new one instead");
                continue;
            }
            out.addAll(lintSql(f, orEmpty(ws.read(m, f)), baseSql));
        }
        return out;
    }

    /**
     * RR's destructive-SQL check (unit-tested). Comments are stripped first: B3 trial 4 escalated because a
     * rollback note in a migration's comment ("DROP INDEX CONCURRENTLY ..., flyway repair") read as a DROP.
     */
    static List<String> destructiveStatements(String file, String rawSql) {
        String sql = rawSql.replaceAll("(?s)/\\*.*?\\*/", " ")
                .replaceAll("--[^\n]*", "")
                .toUpperCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        Matcher mt = Pattern.compile("\\b(DROP\\s+\\w+|TRUNCATE)\\b").matcher(sql);
        while (mt.find()) {
            out.add(file + ": " + mt.group(1).replaceAll("\\s+", " "));
        }
        return out;
    }

    /** Pure part of the migration lint (unit-tested): one new migration against the SQL already applied at the base. */
    static List<String> lintSql(String file, String rawSql, String baseSqlLower) {
        List<String> out = new ArrayList<>();
        String sql = rawSql.toLowerCase(Locale.ROOT).replaceAll("--[^\n]*", "");
        for (String bad :
                List.of("drop table", "drop column", "rename column", "rename to", "truncate", "alter column")) {
            if (sql.contains(bad)) {
                out.add(file + ": '" + bad + "' is not expand-only (destructive migration: high-impact action #4)");
            }
        }
        Matcher idx = Pattern.compile(
                        "create\\s+(unique\\s+)?index\\s+(concurrently\\s+)?(if not exists\\s+)?\\w*\\s*on\\s+(\\w+)")
                .matcher(sql);
        while (idx.find()) {
            String table = idx.group(4);
            boolean existing = baseSqlLower.contains("create table " + table + " ")
                    || baseSqlLower.contains("create table " + table + "(")
                    || baseSqlLower.contains("create table if not exists " + table);
            if (existing && idx.group(2) == null) {
                out.add(file + ": index on existing table " + table + " must use CREATE INDEX CONCURRENTLY");
            }
        }
        return out;
    }

    /** True when the base already contains domain code (a golden base), not just the seeded scaffold. */
    boolean isBrownfield() {
        return !Workspace.git(ws.main(), "ls-tree", "-r", "--name-only", "base", "--", "src/main/java")
                .lines()
                .filter(f -> !f.contains("/common/")
                        && !f.endsWith("ShortlinkApplication.java")
                        && !f.endsWith("package-info.java")
                        && !f.contains("/config/TimeConfig")
                        && !f.contains("/security/SecurityConfig"))
                .toList()
                .isEmpty();
    }

    /**
     * N-1 compatibility (brownfield only): the previous app version's own tests must still pass on the new
     * schema, so the new version can be rolled out (or rolled back) while the old one is running.
     */
    EngineEvent previousVersionOnNewSchema(Command.StartNode c) {
        DockerSandbox m = ws.main();
        boolean migrationsChanged = !Workspace.git(
                        m, "diff", "--name-only", "base", "HEAD", "--", "src/main/resources/db/migration")
                .isBlank();
        if (!migrationsChanged || !isBrownfield()) {
            return null;
        }
        String name = "n1-" + c.attempt();
        DockerSandbox sb = ws.cloneForAttempt(name);
        try {
            // The previous version exactly (files added since the base removed), plus this change's migrations.
            String head = Workspace.git(sb, "rev-parse", "HEAD").strip();
            Workspace.git(sb, "checkout", "-q", "-f", "--detach", "base");
            Workspace.git(sb, "clean", "-q", "-fdx");
            Workspace.git(sb, "checkout", "-q", head, "--", "src/main/resources/db/migration");
            ExecResult r = mvn(sb, "test");
            if (r.timedOut()) {
                return timedOut(c, "N-1 check", BUILD);
            }
            List<String> n1Reports = reports(sb);
            if (n1Reports.isEmpty()) {
                return LiveExecutor.fail(
                        c,
                        FailureKind.TRANSIENT,
                        "N-1 check could not build the previous version (a gate problem, not the change):\n"
                                + feedback.render(feedback.compileErrors(r.stdout())));
            }
            FeedbackFormatter.TestSummary s = feedback.surefire(n1Reports);
            recordGate(
                    c,
                    "gate.n_minus_1",
                    Map.of("tests_run", s.run(), "failures", s.failures() + s.errors(), "ok", r.ok()));
            if (s.run() == 0 || !s.green()) {
                return LiveExecutor.fail(
                        c,
                        FailureKind.PERMANENT,
                        "N-1 check: the previous app version fails on the new schema "
                                + "(roll-out and roll-back need both versions to run on it):\n"
                                + feedback.render(s.problems()));
            }
            return null;
        } finally {
            ws.discard(name);
        }
    }

    /** T4: verify + mutation testing in a clean sandbox; PIT score reported (hard threshold optional). */
    EngineEvent quality(Command.StartNode c) {
        EngineEvent n1 = previousVersionOnNewSchema(c);
        if (n1 != null) {
            return n1;
        }
        String name = "t4-" + c.attempt();
        DockerSandbox sb = ws.cloneForAttempt(name);
        try {
            restoreOwnedConfig(sb);
            ExecResult r = mvnWithin(QUALITY, sb, "verify", "org.pitest:pitest-maven:mutationCoverage");
            Pit after = Pit.parse(ws.read(sb, "target/pit-reports/mutations.xml"));
            int total = after.total();
            int killed = after.killed();
            int score = total == 0 ? 0 : killed * 100 / total;
            recordGate(
                    c,
                    "gate.quality",
                    Map.of(
                            "pit_mutations",
                            total,
                            "pit_killed",
                            killed,
                            "pit_score",
                            score,
                            "verify_ok",
                            r.ok(),
                            "timed_out",
                            r.timedOut(),
                            "seconds",
                            r.millis() / 1000));
            if (r.timedOut()) {
                return timedOut(c, "quality gate (verify + mutation testing)", QUALITY);
            }
            if (r.ok() && constraints().mutationMinChange() != null) {
                EngineEvent delta = mutationDelta(c, after, constraints().mutationMinChange());
                if (delta != null) {
                    return delta;
                }
            }
            if (!r.ok()) {
                return LiveExecutor.fail(
                        c,
                        FailureKind.PERMANENT,
                        "quality gate (verify/static analysis) failed:\n"
                                + String.join(
                                        "\n",
                                        r.stdout()
                                                .lines()
                                                .filter(l -> l.startsWith("[ERROR]"))
                                                .limit(15)
                                                .toList()));
            }
            return LiveExecutor.ok(
                    c, Map.of("pit_score", String.valueOf(score), "pit_mutations", String.valueOf(total)), Set.of());
        } finally {
            ws.discard(name);
        }
    }

    /** PIT's mutations.xml, reduced to what the gate needs. */
    record Pit(int total, int killed, List<String> survivors) {
        private static final Pattern MUTATION =
                Pattern.compile("<mutation [^>]*status='([A-Z_]+)'[^>]*>(.*?)</mutation>", Pattern.DOTALL);

        static Pit parse(String xml) {
            int total = 0;
            int killed = 0;
            List<String> survivors = new ArrayList<>();
            if (xml != null) {
                Matcher m = MUTATION.matcher(xml);
                while (m.find()) {
                    total++;
                    String status = m.group(1);
                    if (status.equals("KILLED") || status.equals("TIMED_OUT")) {
                        killed++;
                    } else {
                        String body = m.group(2);
                        survivors.add(tag(body, "mutatedClass") + ":" + tag(body, "lineNumber") + " "
                                + tag(body, "mutatedMethod") + ": " + tag(body, "description") + " ["
                                + status + "]");
                    }
                }
            }
            return new Pit(total, killed, List.copyOf(survivors));
        }

        private static String tag(String body, String name) {
            Matcher m = Pattern.compile("<" + name + ">(.*?)</" + name + ">", Pattern.DOTALL)
                    .matcher(body);
            return m.find()
                    ? m.group(1)
                            .replace("&lt;", "<")
                            .replace("&gt;", ">")
                            .replace("&quot;", "\"")
                            .replace("&apos;", "'")
                            .replace("&amp;", "&")
                    : "?";
        }

        double percent() {
            return total == 0 ? 0.0 : killed * 100.0 / total;
        }
    }

    /**
     * Pass/fail for a ticket's mutation-score rule: the change's PIT percentage minus the base's must be at
     * least {@code minChange} points. Returns null when it passes, else the feedback.
     */
    static String mutationVerdict(Pit base, Pit after, int minChange) {
        double change = after.percent() - base.percent();
        if (change + 1e-9 >= minChange) {
            return null;
        }
        String need = minChange == 0 ? "must not drop" : "must rise by at least " + minChange + " points";
        StringBuilder sb = new StringBuilder(String.format(
                Locale.ROOT,
                "mutation score %.1f%% (%d/%d) vs %.1f%% (%d/%d) on the base: %+.1f points; the ticket says it %s."
                        + " Add or strengthen tests that kill these surviving mutants:",
                after.percent(),
                after.killed(),
                after.total(),
                base.percent(),
                base.killed(),
                base.total(),
                change,
                need));
        after.survivors().stream().limit(25).forEach(x -> sb.append("\n- ").append(x));
        if (after.survivors().size() > 25) {
            sb.append("\n- ... ").append(after.survivors().size() - 25).append(" more");
        }
        return sb.toString();
    }

    /**
     * Measures PIT on the base revision once per run (recorded as {@code gate.mutation_baseline}, reused on
     * later attempts and after a restart) and applies the ticket's rule. Agents cannot run PIT; this is the
     * orchestrator's job.
     */
    private EngineEvent mutationDelta(Command.StartNode c, Pit after, int minChange) {
        Pit base = null;
        for (var e : log.read(cfg.runId())) {
            if (e.type().equals("gate.mutation_baseline")) {
                base = new Pit(
                        e.payload().path("total").asInt(),
                        e.payload().path("killed").asInt(),
                        List.of());
            }
        }
        if (base == null) {
            String name = "t4-base-" + c.attempt();
            DockerSandbox sb = ws.cloneForAttempt(name);
            try {
                Workspace.git(sb, "checkout", "-q", "-f", "--detach", "base");
                Workspace.git(sb, "clean", "-q", "-fdx");
                ExecResult r = mvnWithin(QUALITY, sb, "test-compile", "org.pitest:pitest-maven:mutationCoverage");
                if (r.timedOut()) {
                    return timedOut(c, "mutation baseline on the base revision", QUALITY);
                }
                base = Pit.parse(ws.read(sb, "target/pit-reports/mutations.xml"));
                if (!r.ok() || base.total() == 0) {
                    return LiveExecutor.fail(
                            c, FailureKind.TRANSIENT, "could not measure the mutation baseline on the base revision");
                }
                recordGate(c, "gate.mutation_baseline", Map.of("total", base.total(), "killed", base.killed()));
            } finally {
                ws.discard(name);
            }
        }
        String verdict = mutationVerdict(base, after, minChange);
        recordGate(
                c,
                "gate.mutation_delta",
                Map.of(
                        "base_percent",
                        Math.round(base.percent() * 10) / 10.0,
                        "percent",
                        Math.round(after.percent() * 10) / 10.0,
                        "min_change",
                        minChange,
                        "ok",
                        verdict == null));
        return verdict == null ? null : LiveExecutor.fail(c, FailureKind.PERMANENT, verdict);
    }

    /**
     * Review rounds in which a proven finding can still block. Review does not converge by itself (a fresh
     * reviewer finds new edge cases each round), so the budget is fixed: a finding first proven after it is
     * deferred to a follow-up ticket and listed in the change record, and the release approver decides.
     */
    static final int REVIEW_BLOCKING_ROUNDS = 2;

    /**
     * J: all verifiers passed; review findings block only when they are high impact and their reproducing
     * test fails now, and only within {@link #REVIEW_BLOCKING_ROUNDS}.
     */
    EngineEvent join(Command.StartNode c, TicketBoard board) {
        try {
            JsonNode findings = LiveExecutor.YAML
                    .readTree(orEmpty(ws.read(ws.main(), "review/findings.yaml")))
                    .path("findings");
            int round = 1
                    + (int) log.read(cfg.runId()).stream()
                            .filter(e -> e.type().equals("gate.review"))
                            .count();
            List<String> confirmed = new ArrayList<>();
            List<String> advisory = new ArrayList<>();
            for (JsonNode f : findings) {
                String line = f.path("id").asText() + " " + f.path("file").asText() + ": "
                        + f.path("issue").asText();
                String repro = f.path("repro_test").asText("");
                String impact = f.path("impact").asText("high");
                if (!"blocking".equals(f.path("severity").asText()) || repro.isBlank() || repro.equals("null")) {
                    advisory.add(line);
                    continue;
                }
                if (!impact.equals("high")) {
                    advisory.add(line + " [" + impact + " impact: does not block]");
                    continue;
                }
                if (reproFails(c, repro)) {
                    confirmed.add(line + " (repro: " + repro + ")");
                } else {
                    advisory.add(line + " [downgraded: repro test does not fail]");
                }
            }
            List<String> deferred = List.of();
            if (round > REVIEW_BLOCKING_ROUNDS && !confirmed.isEmpty()) {
                deferred = List.copyOf(confirmed);
                confirmed = List.of();
                for (String d : deferred) {
                    Map<String, Object> t = new LinkedHashMap<>();
                    t.put("summary", "Review finding proven after the review budget: " + d);
                    t.put(
                            "description",
                            "Proven by a failing test in review round " + round + " of a budget of "
                                    + REVIEW_BLOCKING_ROUNDS
                                    + ". Not fixed in this change; listed in the change record "
                                    + "for the release decision.");
                    t.put("type", "Bug");
                    t.put("origin", "review budget");
                    log.append(NewEvent.of(cfg.runId(), "orchestrator", "ticket.proposed", Json.tree(t))
                            .withNode(c.node())
                            .withAttempt(c.attempt()));
                    board.comment("Proposed follow-up (Bug, review budget): " + d + ". Needs human triage.");
                }
            }
            recordGate(
                    c,
                    "gate.review",
                    Map.of(
                            "round", round,
                            "blocking_rounds", REVIEW_BLOCKING_ROUNDS,
                            "blocking_confirmed", confirmed,
                            "deferred_to_ticket", deferred,
                            "advisory", advisory));
            if (!confirmed.isEmpty()) {
                return LiveExecutor.fail(
                        c,
                        FailureKind.PERMANENT,
                        "review findings with failing reproducing tests:\n- " + String.join("\n- ", confirmed)
                                + "\nMake the review tests under src/test/java/app/shortlink/review/ pass.");
            }
            return LiveExecutor.ok(
                    c,
                    Map.of("advisory", String.valueOf(advisory.size()), "deferred", String.valueOf(deferred.size())),
                    Set.of());
        } catch (IOException e) {
            return LiveExecutor.fail(c, FailureKind.PERMANENT, "review/findings.yaml invalid: " + e.getMessage());
        }
    }

    /**
     * Archives this change's design under {@code docs/design/history/<ticket>.md} and commits it. {@code
     * docs/design/DESIGN.md} is the working design and the next change's architect rewrites it, so anything
     * that must outlive this change (README citations, the release record) points at the archived copy.
     * Agents cannot write {@code docs/design/history/}.
     */
    private String archiveDesign(DockerSandbox m, String ticket) {
        String target = "docs/design/history/" + ticket + ".md";
        String design = ws.read(m, "docs/design/DESIGN.md");
        ws.writeFile(
                m,
                target,
                "<!-- Design of " + ticket + " as released, archived by the orchestrator at release readiness."
                        + " docs/design/DESIGN.md is rewritten by the next change; this file is not. -->\n\n"
                        + design);
        ws.commitOrchestrator("archive the released design of " + ticket + " (" + target + ")");
        return target;
    }

    /** Proven review findings deferred to tickets by the review budget, from the latest review round. */
    List<String> deferredReviewFindings() {
        List<String> out = List.of();
        for (var e : log.read(cfg.runId())) {
            if (e.type().equals("gate.review")) {
                List<String> d = new ArrayList<>();
                e.payload().path("deferred_to_ticket").forEach(n -> d.add(n.asText()));
                out = d;
            }
        }
        return out;
    }

    private boolean reproFails(Command.StartNode c, String reproPath) {
        if (!reproPath.matches("src/test/java/app/shortlink/review/[A-Za-z0-9_/]+\\.java")) {
            return false;
        }
        String cls = reproPath
                .substring("src/test/java/".length(), reproPath.length() - 5)
                .replace('/', '.');
        String name = "j-repro-" + c.attempt() + "-" + Integer.toHexString(cls.hashCode());
        DockerSandbox sb = ws.cloneForAttempt(name);
        try {
            restoreOwnedConfig(sb);
            mvn(sb, "test", "-Dtest=" + cls, "-Dsurefire.failIfNoSpecifiedTests=false");
            List<String> reports = reports(sb);
            if (reports.isEmpty()) {
                return false;
            }
            FeedbackFormatter.TestSummary s = feedback.surefire(reports);
            return s.run() > 0 && (s.failures() + s.errors()) > 0;
        } finally {
            ws.discard(name);
        }
    }

    // ------------------------------------------------------------------ release readiness

    /** RR: Definition of Done + change record. Everything upstream already passed (the graph guarantees it). */
    EngineEvent releaseReadiness(Command.StartNode c, TicketBoard board) {
        DockerSandbox m = ws.main();
        String files = Workspace.git(m, "diff", "--name-only", "base", "HEAD");
        List<String> changed = files.lines().toList();
        boolean migration = changed.stream().anyMatch(f -> f.contains("db/migration/"));
        Map<String, String> external = externalChanges();
        List<String> destructive = new ArrayList<>();
        for (String f : changed.stream().filter(f -> f.endsWith(".sql")).toList()) {
            if (external.containsKey(f)) {
                continue; // another team's merged change: theirs to approve, and T2 already holds it unedited
            }
            destructive.addAll(destructiveStatements(f, orEmpty(ws.read(m, f))));
        }
        List<String> missingDocs = new ArrayList<>();
        for (String required : List.of("README.md", "api/openapi.yaml", "docs/design/DESIGN.md")) {
            if (ws.read(m, required) == null) {
                missingDocs.add(required);
            }
        }
        if (!destructive.isEmpty()) {
            return LiveExecutor.fail(
                    c,
                    FailureKind.POLICY,
                    "destructive migration detected: requires approval (high-impact #4): "
                            + String.join("; ", destructive));
        }
        if (!missingDocs.isEmpty()) {
            return LiveExecutor.fail(c, FailureKind.PERMANENT, "Definition of Done: missing " + missingDocs);
        }
        String budgetBlock = errorBudgetBlock();
        if (budgetBlock != null) {
            return LiveExecutor.fail(c, FailureKind.POLICY, budgetBlock);
        }
        String flag = constraints().featureFlag();
        if (flag != null) {
            String yml = orEmpty(ws.read(m, "src/main/resources/application.yml"));
            if (!flagDefaultsOff(yml, flag)) {
                return LiveExecutor.fail(
                        c,
                        FailureKind.PERMANENT,
                        "the change must ship dark: property " + flag
                                + " must exist in application.yml with default false");
            }
        }
        String freeze = activeFreeze(m);
        if (freeze != null) {
            if (!constraints().emergency()) {
                return LiveExecutor.fail(
                        c,
                        FailureKind.POLICY,
                        "change freeze in effect (" + freeze + "): only emergency changes "
                                + "may release, through break-glass");
            }
            recordGate(c, "breakglass.used", Map.of("freeze", freeze, "requires", "retrospective approval"));
            board.comment("BREAK-GLASS: released during a change freeze (" + freeze
                    + "); a retrospective approval is required.");
        }
        String risk = migration ? "medium (schema change, expand-only)" : "low";
        String designRecord = archiveDesign(m, board.key());
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("change_id", "CHG-" + cfg.runId());
        record.put("ticket", board.key());
        record.put("type", "normal");
        record.put("risk", risk);
        record.put(
                "components",
                changed.stream()
                        .map(f -> f.replaceAll("/[^/]+$", ""))
                        .distinct()
                        .sorted()
                        .toList());
        record.put("implementer", "agents (see run log)");
        record.put("approvals", "H2 spec+contract+plan, H3 release (signed; see log)");
        record.put(
                "backout",
                migration
                        ? "revert the merge commit; migrations are additive (expand), so the previous version runs on the new schema"
                        : "revert the merge commit");
        record.put("verification", "T1 acceptance+holdout, T2 security, T3 review, T4 quality (see gate events)");
        record.put("open_review_findings", deferredReviewFindings());
        record.put("design_record", designRecord);
        try {
            Files.writeString(cfg.runDir().resolve("CHANGE-RECORD.json"), Json.write(record));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        recordGate(c, "gate.release_readiness", record);
        scoreImpact(c, m, changed);
        board.transition("In Review", "release candidate ready; awaiting sign-off");
        return LiveExecutor.ok(
                c,
                Map.of(
                        "change_record",
                        Hashing.canonical(record),
                        "head",
                        Workspace.git(m, "rev-parse", "HEAD").strip()),
                Set.of());
    }

    /**
     * Error-budget policy: when any objective's budget is exhausted, only Bug tickets may release.
     * The status file is simulated (we run no monitoring stack); a run may point at its own copy.
     */
    String errorBudgetBlock() {
        try {
            Path status = Files.exists(cfg.runDir().resolve("error-budget.status.json"))
                    ? cfg.runDir().resolve("error-budget.status.json")
                    : cfg.root().resolve("slo/error-budget.status.json");
            if (!Files.exists(status)) {
                return null;
            }
            JsonNode objectives = Json.MAPPER.readTree(Files.readString(status)).path("objectives");
            List<String> exhausted = new ArrayList<>();
            objectives.fields().forEachRemaining(e -> {
                if (e.getValue().path("remaining").asDouble(1) <= 0) {
                    exhausted.add(e.getKey());
                }
            });
            String type = LiveExecutor.YAML
                    .readTree(Files.readString(cfg.ticket()))
                    .path("type")
                    .asText("");
            if (!exhausted.isEmpty() && !type.equals("Bug")) {
                return "error budget exhausted for " + exhausted
                        + ": only Bug fixes may release until it recovers (ticket type " + type + ")";
            }
            return null;
        } catch (IOException e) {
            return "error budget status unreadable (fail closed): " + e.getMessage();
        }
    }

    /** Brownfield: precision/recall of the architect's predicted impact and of the deterministic baseline. */
    private void scoreImpact(Command.StartNode c, DockerSandbox m, List<String> changed) {
        String predicted = ws.read(m, "docs/design/impact.yaml");
        if (predicted == null) {
            return;
        }
        java.util.Set<String> actual = new java.util.TreeSet<>(
                changed.stream().filter(f -> f.startsWith("src/main/")).toList());
        if (actual.isEmpty()) {
            // B4 (src/main frozen): precision and recall over zero files would read as a miss.
            recordGate(c, "impact.score", Map.of("not_applicable", "no production files changed"));
            return;
        }
        java.util.Set<String> agent = new java.util.TreeSet<>();
        try {
            LiveExecutor.YAML.readTree(predicted).path("files").forEach(f -> agent.add(f.asText()));
        } catch (IOException e) {
            return;
        }
        java.util.Set<String> baseline = new java.util.TreeSet<>();
        for (var e : log.read(cfg.runId())) {
            if (e.type().equals("impact.baseline")) {
                e.payload().path("candidates").forEach(f -> baseline.add(f.asText()));
            }
        }
        var a = ImpactBaseline.Score.of(agent, actual);
        var b = ImpactBaseline.Score.of(baseline, actual);
        recordGate(
                c,
                "impact.score",
                Map.of(
                        "actual_files",
                        actual.size(),
                        "architect",
                        Map.of(
                                "predicted",
                                a.predicted(),
                                "hits",
                                a.hits(),
                                "precision",
                                a.precision(),
                                "recall",
                                a.recall()),
                        "deterministic_baseline",
                        Map.of(
                                "predicted",
                                b.predicted(),
                                "hits",
                                b.hits(),
                                "precision",
                                b.precision(),
                                "recall",
                                b.recall())));
    }

    static boolean flagDefaultsOff(String applicationYml, String flag) {
        try {
            JsonNode n = LiveExecutor.YAML.readTree(applicationYml);
            for (String part : flag.split("\\.", 0)) {
                n = n.path(part);
            }
            return n.isBoolean() ? !n.asBoolean() : n.asText("").equals("false");
        } catch (IOException e) {
            return false;
        }
    }

    /** The release calendar in the repo (owned by release management): a freeze window covering now, or null. */
    String activeFreeze(DockerSandbox m) {
        String cal = ws.read(m, "release-calendar.yaml");
        if (cal == null) {
            return null;
        }
        try {
            java.time.Instant now = java.time.Instant.now();
            for (JsonNode w : LiveExecutor.YAML.readTree(cal).path("freezes")) {
                java.time.Instant from = java.time.Instant.parse(w.path("from").asText());
                java.time.Instant to = java.time.Instant.parse(w.path("to").asText());
                if (!now.isBefore(from) && now.isBefore(to)) {
                    return w.path("reason").asText("freeze") + " until " + to;
                }
            }
            return null;
        } catch (IOException | java.time.format.DateTimeParseException e) {
            return "release-calendar.yaml unreadable (fail closed)";
        }
    }

    /** Owners (from CODEOWNERS at the base) of the files this change touched. */
    java.util.Set<String> owners(DockerSandbox m) {
        String co = gitShow(m, "base:CODEOWNERS");
        java.util.Set<String> out = new java.util.TreeSet<>();
        if (co == null) {
            return out;
        }
        List<String> changed =
                Workspace.git(m, "diff", "--name-only", "base", "HEAD").lines().toList();
        for (String line : co.lines()
                .map(String::strip)
                .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                .toList()) {
            String[] parts = line.split("\\s+", 0);
            var matcher = java.nio.file.FileSystems.getDefault().getPathMatcher("glob:" + parts[0]);
            if (changed.stream().anyMatch(f -> matcher.matches(java.nio.file.Path.of(f)))) {
                for (int i = 1; i < parts.length; i++) {
                    out.add(parts[i]);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ helpers

    /** Put back the orchestrator-owned build and verification config, and remove anything that could hide failures. */
    private void restoreOwnedConfig(DockerSandbox sb) {
        Path scaffold = cfg.root().resolve("app-scaffold");
        sb.exec(
                List.of(
                        "sh",
                        "-c",
                        "rm -f src/test/resources/junit-platform.properties; "
                                + "rm -rf src/test/resources/META-INF/services; rm -rf .mvn"),
                Duration.ofSeconds(20));
        sandboxes.load(sb, scaffold, List.of("./src/main", "./CONVENTIONS.md", "./src/test/java/app/shortlink/common"));
    }

    private static String gitShow(DockerSandbox sb, String rev) {
        ExecResult r = sb.exec(List.of("git", "show", rev), Duration.ofSeconds(20));
        return r.ok() ? r.stdout() : null;
    }

    private static ExecResult mvn(DockerSandbox sb, String... goals) {
        return mvnWithin(BUILD, sb, goals);
    }

    private static ExecResult mvnWithin(Duration limit, DockerSandbox sb, String... goals) {
        List<String> argv = new ArrayList<>(List.of("mvn", "-B", "-o", "-ntp"));
        argv.addAll(List.of(goals));
        sb.exec(List.of("rm", "-rf", "target/surefire-reports"), Duration.ofSeconds(20));
        return sb.exec(argv, limit);
    }

    /**
     * A build that hit its time limit says nothing about the code under test, and its log has no [ERROR]
     * lines to feed back: the gate itself could not run. TRANSIENT makes the scheduler retry the gate (never
     * rework the task) and escalate with this message when retries run out.
     */
    static EngineEvent timedOut(Command.StartNode c, String gate, Duration limit) {
        return LiveExecutor.fail(
                c,
                FailureKind.TRANSIENT,
                gate + " timed out after " + limit.toMinutes() + " min (a gate time limit, not a code defect)");
    }

    private static List<String> reports(DockerSandbox sb) {
        ExecResult ls =
                sb.exec(List.of("find", "target/surefire-reports", "-name", "TEST-*.xml"), Duration.ofSeconds(20));
        List<String> out = new ArrayList<>();
        if (!ls.ok()) {
            return out;
        }
        for (String f : ls.stdout().lines().sorted().toList()) {
            ExecResult r =
                    sb.execBytes(List.of("cat", "--", f), Duration.ofSeconds(20)); // reports can exceed the text cap
            if (r.ok()) {
                out.add(r.stdout());
            }
        }
        return out;
    }

    private void recordGate(Command.StartNode c, String type, Map<String, Object> payload) {
        log.append(NewEvent.of(cfg.runId(), "gate", type, Json.tree(payload))
                .withNode(c.node())
                .withAttempt(c.attempt()));
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
