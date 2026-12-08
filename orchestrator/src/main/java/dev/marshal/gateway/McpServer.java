package dev.marshal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.marshal.util.Json;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal MCP server over stdio (newline-delimited JSON-RPC 2.0) exposing the {@link Gateway}'s
 * tools. Hand-written so the whole trust boundary fits on one screen: initialize, tools/list,
 * tools/call, ping. Stdout carries protocol messages only; diagnostics go to stderr.
 */
public final class McpServer {

    private static final String DEFAULT_PROTOCOL = "2025-06-18";
    private final Gateway gateway;
    private final PrintStream out;

    public McpServer(Gateway gateway, PrintStream out) {
        this.gateway = gateway;
        this.out = out;
    }

    public void serve(InputStream in) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode msg;
            try {
                msg = Json.MAPPER.readTree(line);
            } catch (IOException e) {
                send(error(null, -32700, "parse error"));
                continue;
            }
            JsonNode id = msg.get("id");
            String method = msg.path("method").asText("");
            if (id == null || id.isNull()) {
                continue; // notification (e.g. notifications/initialized): no reply
            }
            send(handle(id, method, msg.path("params")));
        }
    }

    private Map<String, Object> handle(JsonNode id, String method, JsonNode params) {
        return switch (method) {
            case "initialize" ->
                result(
                        id,
                        Map.of(
                                "protocolVersion",
                                        params.path("protocolVersion").asText(DEFAULT_PROTOCOL),
                                "capabilities", Map.of("tools", Map.of("listChanged", false)),
                                "serverInfo", Map.of("name", "marshal-gateway", "version", "0.1.0")));
            case "ping" -> result(id, Map.of());
            case "tools/list" ->
                result(
                        id,
                        Map.of(
                                "tools",
                                gateway.tools().stream()
                                        .map(t -> Map.of(
                                                "name",
                                                t.name(),
                                                "description",
                                                t.description(),
                                                "inputSchema",
                                                t.inputSchema()))
                                        .toList()));
            case "tools/call" -> {
                String name = params.path("name").asText("");
                JsonNode args = params.has("arguments") ? params.get("arguments") : Json.MAPPER.createObjectNode();
                Gateway.ToolResult r = gateway.call(name, args);
                yield result(
                        id,
                        Map.of(
                                "content", List.of(Map.of("type", "text", "text", r.text())),
                                "isError", r.isError()));
            }
            default -> error(id, -32601, "method not found: " + method);
        };
    }

    private static Map<String, Object> result(JsonNode id, Object result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("result", result);
        return m;
    }

    private static Map<String, Object> error(JsonNode id, int code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        ObjectNode err = Json.MAPPER.createObjectNode().put("code", code).put("message", message);
        m.put("error", err);
        return m;
    }

    private synchronized void send(Map<String, Object> msg) {
        out.println(Json.write(msg));
        out.flush();
    }
}
