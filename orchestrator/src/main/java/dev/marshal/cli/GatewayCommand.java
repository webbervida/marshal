package dev.marshal.cli;

import dev.marshal.gateway.Gateway;
import dev.marshal.gateway.JsonlAuditSink;
import dev.marshal.gateway.McpServer;
import dev.marshal.sandbox.DockerSandbox;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** Serve the gateway as a stdio MCP server for one agent session. Launched by the agent runtime, not by people. */
@Command(name = "gateway", description = "Serve the tool gateway over MCP stdio for one agent session.")
final class GatewayCommand implements Callable<Integer> {

    @Option(names = "--container", required = true, description = "sandbox container name")
    String container;

    @Option(names = "--role", required = true, description = "agent role: implementer | reviewer | architect")
    String role;

    @Option(names = "--journal", required = true, description = "JSONL journal file for gateway events")
    Path journal;

    @Option(names = "--log-dir", required = true, description = "directory for raw build/test logs")
    Path logDir;

    @Option(
            names = "--contract-unfrozen",
            description = "lift the contract write denial (test-author before freeze only)")
    boolean contractUnfrozen;

    @Option(names = "--deny-file", description = "extra write-deny globs from the ticket's constraints, one per line")
    Path denyFile;

    @Override
    public Integer call() throws Exception {
        java.util.List<String> denies = denyFile == null
                ? java.util.List.of()
                : java.nio.file.Files.readAllLines(denyFile).stream()
                        .map(String::strip)
                        .filter(l -> !l.isEmpty())
                        .toList();
        var gateway = new Gateway(
                new DockerSandbox(container), new JsonlAuditSink(journal), role, logDir, !contractUnfrozen, denies);
        new McpServer(gateway, System.out).serve(System.in);
        return 0;
    }
}
