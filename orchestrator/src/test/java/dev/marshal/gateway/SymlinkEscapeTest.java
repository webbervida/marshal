package dev.marshal.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.sandbox.ExecResult;
import dev.marshal.sandbox.Sandbox;
import dev.marshal.util.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SEC-02: a path the agent names must resolve, inside the sandbox, to exactly itself. A symlink anywhere on
 * it, pointing outside the workspace or back inside it, is refused for reads and writes alike. Runs the
 * gateway against a real directory with real symlinks; only the container is replaced by a local process.
 */
class SymlinkEscapeTest {

    @TempDir
    Path tmp;

    Path root;
    Path outside;
    List<String> rules;
    Gateway gw;

    /** Runs argv in the workspace directory on this host: the same commands the container would run. */
    record LocalSandbox(Path dir) implements Sandbox {
        @Override
        public String root() {
            return dir.toString();
        }

        @Override
        public ExecResult exec(List<String> argv, byte[] stdin, Duration timeout) {
            try {
                Process p = new ProcessBuilder(argv).directory(dir.toFile()).start();
                try (OutputStream in = p.getOutputStream()) {
                    in.write(stdin);
                }
                byte[] out = readAll(p.getInputStream());
                String err = new String(readAll(p.getErrorStream()), StandardCharsets.UTF_8);
                return new ExecResult(p.waitFor(), out, err, false, false, 0);
            } catch (IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        private static byte[] readAll(InputStream s) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            s.transferTo(b);
            return b.toByteArray();
        }
    }

    @BeforeEach
    void workspace() throws IOException {
        root = Files.createDirectories(tmp.resolve("ws")).toRealPath();
        outside = Files.createDirectories(tmp.resolve("outside")).toRealPath();
        Files.writeString(outside.resolve("secret.txt"), "outside the workspace");
        Path main = Files.createDirectories(root.resolve("src/main/java/app"));
        Files.writeString(main.resolve("Real.java"), "class Real {}");
        Files.createSymbolicLink(main.resolve("out"), outside);
        Files.createSymbolicLink(main.resolve("loop"), root.resolve("src"));
        Files.createSymbolicLink(main.resolve("Alias.java"), main.resolve("Real.java"));
        rules = new ArrayList<>();
        AuditSink audit = (type, payload) -> {
            if (type.equals("gateway.call") && payload.get("rule") != null) {
                rules.add(String.valueOf(payload.get("rule")));
            }
        };
        gw = new Gateway(new LocalSandbox(root), audit, "implementer", tmp.resolve("logs"));
    }

    private Gateway.ToolResult call(String tool, Map<String, Object> args) {
        return gw.call(tool, Json.tree(args));
    }

    @Test
    void anOrdinaryPathIsAllowed() {
        assertThat(call("read_file", Map.of("path", "src/main/java/app/Real.java"))
                        .isError())
                .isFalse();
        assertThat(call("create_file", Map.of("path", "src/main/java/app/New.java", "content", "class New {}"))
                        .isError())
                .isFalse();
        assertThat(rules).isEmpty();
    }

    @Test
    void readingThroughASymlinkToOutsideIsDenied() {
        Gateway.ToolResult r = call("read_file", Map.of("path", "src/main/java/app/out/secret.txt"));
        assertThat(r.isError()).isTrue();
        assertThat(r.text()).contains("SEC-02");
        assertThat(rules).containsExactly("SEC-02");
    }

    @Test
    void writingThroughASymlinkToOutsideIsDeniedAndWritesNothing() {
        Gateway.ToolResult r =
                call("create_file", Map.of("path", "src/main/java/app/out/planted.java", "content", "class P {}"));
        assertThat(r.text()).contains("SEC-02");
        assertThat(outside.resolve("planted.java")).doesNotExist();
    }

    @Test
    void aSymlinkBackInsideTheWorkspaceIsAlsoDenied() {
        assertThat(call("read_file", Map.of("path", "src/main/java/app/loop/main/java/app/Real.java"))
                        .text())
                .contains("SEC-02");
        assertThat(call("read_file", Map.of("path", "src/main/java/app/Alias.java"))
                        .text())
                .contains("SEC-02");
    }
}
