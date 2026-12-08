package dev.marshal.sandbox;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Container lifecycle for sandboxes: start hardened, load files, export/import the workspace as a
 * git bundle (the durable checkpoint that survives a lost container), remove.
 */
public final class SandboxManager {

    private static final Duration DOCKER = Duration.ofMinutes(2);
    private final String image;

    public SandboxManager(String image) {
        this.image = image;
    }

    public boolean exists(String name) {
        return DockerSandbox.run(List.of("docker", "inspect", "-f", "{{.State.Running}}", name), new byte[0], DOCKER)
                .stdout()
                .strip()
                .equals("true");
    }

    /** Start a hardened sandbox and wait until its private Postgres accepts connections. */
    public DockerSandbox start(String name) {
        DockerSandbox.run(List.of("docker", "rm", "-f", name), new byte[0], DOCKER);
        ExecResult r = DockerSandbox.run(DockerSandbox.startArgs(name, image), new byte[0], DOCKER);
        if (!r.ok()) {
            throw new IllegalStateException("sandbox start failed: " + r.stderr());
        }
        DockerSandbox sb = new DockerSandbox(name);
        for (int i = 0; i < 60; i++) {
            if (sb.exec(List.of("pg_isready", "-h", "localhost", "-q"), Duration.ofSeconds(5))
                    .ok()) {
                return sb;
            }
            sleep(500);
        }
        throw new IllegalStateException("sandbox postgres did not become ready: " + name);
    }

    public void remove(String name) {
        DockerSandbox.run(List.of("docker", "rm", "-f", name), new byte[0], DOCKER);
    }

    /** Copy a host directory's contents into the workspace (excluding build output), overwriting files. */
    public void load(DockerSandbox sb, Path dir, List<String> excludes) {
        List<String> tar = new ArrayList<>(List.of("tar", "-C", dir.toString(), "--exclude=target", "--exclude=.git"));
        excludes.forEach(e -> tar.add("--exclude=" + e));
        tar.addAll(List.of("-cf", "-", "."));
        ExecResult packed = DockerSandbox.runBytes(tar, Duration.ofMinutes(2));
        ExecResult r = sb.exec(List.of("tar", "-xf", "-", "-C", sb.root()), packed.bytes(), Duration.ofMinutes(2));
        if (!r.ok()) {
            throw new IllegalStateException("load failed: " + r.stderr());
        }
    }

    /** Copy selected workspace paths from one sandbox to another. */
    public void copy(DockerSandbox from, DockerSandbox to, List<String> paths) {
        List<String> argv = new ArrayList<>(List.of("tar", "-cf", "-", "--exclude=target"));
        argv.addAll(paths);
        ExecResult packed = from.execBytes(argv, Duration.ofMinutes(2));
        if (!packed.ok()) {
            throw new IllegalStateException("copy pack failed: " + packed.stderr());
        }
        ExecResult r = to.exec(List.of("tar", "-xf", "-", "-C", to.root()), packed.bytes(), Duration.ofMinutes(2));
        if (!r.ok()) {
            throw new IllegalStateException("copy unpack failed: " + r.stderr());
        }
    }

    /** Write the workspace's full git history to a host file (durable checkpoint). */
    public void exportBundle(DockerSandbox sb, Path file) {
        ExecResult r = sb.exec(List.of("git", "bundle", "create", "/tmp/ws.bundle", "--all"), Duration.ofMinutes(1));
        if (!r.ok()) {
            throw new IllegalStateException("bundle failed: " + r.stderr());
        }
        ExecResult out = sb.execBytes(List.of("cat", "/tmp/ws.bundle"), Duration.ofMinutes(1));
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, out.bytes());
            Files.move(
                    tmp,
                    file,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Recreate a workspace from a bundle (after the container was lost), checked out at {@code ref}. */
    public void importBundle(DockerSandbox sb, Path file, String ref) {
        try {
            byte[] bytes = Files.readAllBytes(file);
            sb.exec(List.of("sh", "-c", "cat > /tmp/ws.bundle"), bytes, Duration.ofMinutes(1));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ExecResult r = sb.exec(
                List.of(
                        "sh",
                        "-c",
                        "git clone -q /tmp/ws.bundle /tmp/ws && cp -a /tmp/ws/. /workspace/ && cd /workspace"
                                + " && git fetch -q /tmp/ws.bundle '+refs/tags/*:refs/tags/*' && git checkout -q \"$1\"",
                        "sh",
                        ref),
                Duration.ofMinutes(2));
        if (!r.ok()) {
            throw new IllegalStateException("bundle import failed: " + r.stderr());
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
