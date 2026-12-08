package dev.marshal.agents;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.gateway.Gateway;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Runs one agent attempt on headless Claude Code with the Marshal gateway as its only tool.
 *
 * <p>Built-in tools are disabled ({@code --tools ""}), only our MCP server is loaded
 * ({@code --strict-mcp-config}), user settings and hooks are excluded ({@code --setting-sources
 * project} from an empty working directory), and the system prompt is ours ({@code --system-prompt}).
 * The session's init event lists the tools it actually received; the run fails closed if that set
 * is anything other than the role's gateway tools.
 */
public final class AgentRunner {

    public record AgentSpec(
            String role,
            String model,
            String effort,
            String systemPrompt,
            String userPrompt,
            boolean contractUnfrozen,
            Duration timeout,
            List<String> ticketDenies) {
        public AgentSpec(
                String role,
                String model,
                String effort,
                String systemPrompt,
                String userPrompt,
                boolean contractUnfrozen,
                Duration timeout) {
            this(role, model, effort, systemPrompt, userPrompt, contractUnfrozen, timeout, List.of());
        }
    }

    public enum Outcome {
        FINISHED,
        BLOCKED,
        NO_FINISH,
        PROVIDER_ERROR,
        PLAN_LIMIT,
        TIMEOUT,
        TOOLSET_MISMATCH,
        /** The orchestrator cancelled the attempt (stop, rework of its region); not a provider failure. */
        CANCELLED
    }

    private final Set<String> cancelled = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public record AgentResult(
            Outcome outcome,
            Map<String, Object> finish,
            String requestedModel,
            Set<String> modelsUsed,
            String claudeVersion,
            List<String> toolsOffered,
            long inputTokens,
            long outputTokens,
            long cacheReadTokens,
            double listPriceUsd,
            long seconds,
            int turns,
            String promptHash,
            String detail) {

        AgentResult cancelled() {
            return new AgentResult(
                    Outcome.CANCELLED,
                    finish,
                    requestedModel,
                    modelsUsed,
                    claudeVersion,
                    toolsOffered,
                    inputTokens,
                    outputTokens,
                    cacheReadTokens,
                    listPriceUsd,
                    seconds,
                    turns,
                    promptHash,
                    "cancelled by the orchestrator");
        }
    }

    private final Path gatewayJar;
    private final String claudeBin;
    private final Map<String, Process> running = new ConcurrentHashMap<>();

    public AgentRunner(Path gatewayJar, String claudeBin) {
        this.gatewayJar = gatewayJar;
        this.claudeBin = claudeBin;
    }

    /** Kill a running attempt (cancellation). Its result will be stale and ignored by the scheduler. */
    public void cancel(String attemptKey) {
        Process p = running.remove(attemptKey);
        if (p != null) {
            cancelled.add(attemptKey);
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
        }
    }

    public AgentResult run(String attemptKey, AgentSpec spec, String container, Path attemptDir) {
        try {
            Files.createDirectories(attemptDir);
            Path journal = attemptDir.resolve("gateway.jsonl");
            Path mcp = attemptDir.resolve("mcp.json");
            List<String> gwArgs = new ArrayList<>(List.of(
                    "-jar",
                    gatewayJar.toString(),
                    "gateway",
                    "--container",
                    container,
                    "--role",
                    spec.role(),
                    "--journal",
                    journal.toString(),
                    "--log-dir",
                    attemptDir.resolve("logs").toString()));
            if (spec.contractUnfrozen()) {
                gwArgs.add("--contract-unfrozen");
            }
            if (!spec.ticketDenies().isEmpty()) {
                Path deny = attemptDir.resolve("ticket-denies.txt");
                Files.writeString(deny, String.join("\n", spec.ticketDenies()) + "\n");
                gwArgs.addAll(List.of("--deny-file", deny.toString()));
            }
            Files.writeString(
                    mcp,
                    Json.write(Map.of(
                            "mcpServers",
                            Map.of("marshal", Map.of("type", "stdio", "command", "java", "args", gwArgs)))));
            Set<String> roleTools = Gateway.ROLE_TOOLS.getOrDefault(spec.role(), Set.of());
            String allowed =
                    roleTools.stream().sorted().map(t -> "mcp__marshal__" + t).collect(Collectors.joining(","));

            List<String> cmd = new ArrayList<>(List.of(
                    claudeBin,
                    "-p",
                    spec.userPrompt(),
                    "--system-prompt",
                    spec.systemPrompt(),
                    "--model",
                    spec.model(),
                    "--tools",
                    "",
                    "--strict-mcp-config",
                    "--mcp-config",
                    mcp.toString(),
                    "--allowedTools",
                    allowed,
                    "--setting-sources",
                    "project",
                    "--no-session-persistence",
                    "--output-format",
                    "stream-json",
                    "--verbose"));
            if (spec.effort() != null) {
                cmd.addAll(List.of("--effort", spec.effort()));
            }
            Files.writeString(attemptDir.resolve("prompt.system.md"), spec.systemPrompt());
            Files.writeString(attemptDir.resolve("prompt.user.md"), spec.userPrompt());
            String promptHash = Hashing.sha256(spec.systemPrompt() + "\u0000" + spec.userPrompt());

            Path cwd = Files.createTempDirectory("marshal-agent-");
            Path stream = attemptDir.resolve("agent.stream.jsonl");
            ProcessBuilder pb = new ProcessBuilder(cmd)
                    .directory(cwd.toFile())
                    .redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
                    .redirectOutput(stream.toFile())
                    .redirectError(attemptDir.resolve("agent.stderr").toFile());
            pb.environment().put("DISABLE_AUTOUPDATER", "1");
            long start = System.nanoTime();
            Process p = pb.start();
            running.put(attemptKey, p);
            boolean done;
            try {
                done = p.waitFor(spec.timeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                cancel(attemptKey);
                throw new IllegalStateException("interrupted", e);
            } finally {
                running.remove(attemptKey);
            }
            if (!done) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
            long seconds = (System.nanoTime() - start) / 1_000_000_000L;
            deleteQuietly(cwd);
            AgentResult parsed = parse(spec, stream, journal, roleTools, promptHash, seconds, !done);
            return cancelled.remove(attemptKey) && parsed.finish() == null ? parsed.cancelled() : parsed;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static AgentResult parse(
            AgentSpec spec,
            Path stream,
            Path journal,
            Set<String> roleTools,
            String promptHash,
            long seconds,
            boolean timedOut)
            throws IOException {
        List<String> lines = Files.exists(stream) ? Files.readAllLines(stream) : List.of();
        List<String> tools = List.of();
        String version = null;
        JsonNode result = null;
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode n = Json.MAPPER.readTree(line);
            if ("system".equals(n.path("type").asText())
                    && "init".equals(n.path("subtype").asText())) {
                List<String> t = new ArrayList<>();
                n.path("tools").forEach(x -> t.add(x.asText()));
                tools = List.copyOf(t);
                version = n.path("claude_code_version").asText(null);
            } else if ("result".equals(n.path("type").asText())) {
                result = n;
            }
        }
        Set<String> expected =
                roleTools.stream().map(t -> "mcp__marshal__" + t).collect(Collectors.toCollection(TreeSet::new));
        Map<String, Object> finish = readFinish(journal);
        Set<String> models = new TreeSet<>();
        long in = 0;
        long out = 0;
        long cache = 0;
        double usd = 0;
        int turns = 0;
        String detail = "";
        if (result != null) {
            result.path("modelUsage").fieldNames().forEachRemaining(models::add);
            in = result.path("usage").path("input_tokens").asLong()
                    + result.path("usage").path("cache_creation_input_tokens").asLong();
            out = result.path("usage").path("output_tokens").asLong();
            cache = result.path("usage").path("cache_read_input_tokens").asLong();
            usd = result.path("total_cost_usd").asDouble();
            turns = result.path("num_turns").asInt();
            detail = result.path("result").asText("");
        }
        Outcome outcome;
        if (result != null && tools.isEmpty()) {
            // Fail closed: a session that produced a result but never reported its tool list cannot be checked.
            outcome = Outcome.TOOLSET_MISMATCH;
            detail = "session did not report its tool list; expected exactly " + expected;
        } else if (!tools.isEmpty() && !new TreeSet<>(tools).equals(expected)) {
            outcome = Outcome.TOOLSET_MISMATCH;
            detail = "session received tools " + tools + ", expected exactly " + expected;
        } else if (timedOut) {
            outcome = Outcome.TIMEOUT;
        } else if (finish != null) {
            outcome = "blocked".equals(finish.get("status")) ? Outcome.BLOCKED : Outcome.FINISHED;
        } else if (result == null || result.path("is_error").asBoolean(false)) {
            String text = (detail + " "
                            + (result == null ? "" : result.path("subtype").asText()))
                    .toLowerCase(java.util.Locale.ROOT);
            outcome = text.contains("usage limit") || text.contains("limit reached")
                    ? Outcome.PLAN_LIMIT
                    : Outcome.PROVIDER_ERROR;
        } else {
            outcome = Outcome.NO_FINISH;
        }
        return new AgentResult(
                outcome,
                finish,
                spec.model(),
                models,
                version,
                tools,
                in,
                out,
                cache,
                usd,
                seconds,
                turns,
                promptHash,
                detail.length() > 500 ? detail.substring(0, 500) : detail);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readFinish(Path journal) throws IOException {
        if (!Files.exists(journal)) {
            return null;
        }
        Map<String, Object> finish = null;
        for (String line : Files.readAllLines(journal)) {
            JsonNode n = Json.MAPPER.readTree(line);
            if ("agent.finished".equals(n.path("type").asText())) {
                finish = Json.MAPPER.convertValue(n.path("payload"), LinkedHashMap.class);
            }
        }
        return finish;
    }

    private static void deleteQuietly(Path dir) {
        try (var s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder())
                    .forEach(f -> f.toFile().delete());
        } catch (IOException ignored) {
            // temp dir cleanup is best effort
        }
    }
}
