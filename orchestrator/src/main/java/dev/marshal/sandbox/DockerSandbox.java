package dev.marshal.sandbox;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A long-lived hardened container driven through {@code docker exec}. The container is started
 * with no network, all capabilities dropped, a read-only root and tmpfs workspace (see
 * {@link #startArgs}). The Docker socket is never mounted into it.
 */
public final class DockerSandbox implements Sandbox {

    private static final int MAX_TEXT = 256 * 1024;
    private static final int MAX_BYTES = 512 * 1024 * 1024;
    private final String container;
    private final String user;

    public DockerSandbox(String container) {
        this(container, "10001");
    }

    public DockerSandbox(String container, String user) {
        this.container = container;
        this.user = user;
    }

    public String container() {
        return container;
    }

    @Override
    public String root() {
        return "/workspace";
    }

    /** The exact {@code docker run} hardening flags. Kept in one place so docs and tests can cite them. */
    public static List<String> startArgs(String name, String image) {
        return List.of(
                "docker",
                "run",
                "-d",
                "--name",
                name,
                "--network",
                "none",
                "--cap-drop",
                "ALL",
                "--security-opt",
                "no-new-privileges",
                "--read-only",
                "--tmpfs",
                "/workspace:rw,uid=10001,gid=10001,size=1g,exec",
                "--tmpfs",
                "/pgdata:rw,uid=10001,gid=10001,size=512m",
                "--tmpfs",
                "/tmp:rw,uid=10001,gid=10001,size=1g,exec",
                "--pids-limit",
                "512",
                "--memory",
                "3g",
                "--cpus",
                "4",
                image);
    }

    @Override
    public ExecResult exec(List<String> argv, byte[] stdin, Duration timeout) {
        List<String> cmd = new ArrayList<>(List.of("docker", "exec", "-i", "-u", user, "-w", root(), container));
        cmd.addAll(argv);
        return run(cmd, stdin, timeout, MAX_TEXT);
    }

    /** Like {@link #exec} but for large binary output (tar streams, bundles). */
    @Override
    public ExecResult execBytes(List<String> argv, Duration timeout) {
        List<String> cmd = new ArrayList<>(List.of("docker", "exec", "-i", "-u", user, "-w", root(), container));
        cmd.addAll(argv);
        return run(cmd, new byte[0], timeout, MAX_BYTES);
    }

    /** Host command with large binary output. */
    public static ExecResult runBytes(List<String> cmd, Duration timeout) {
        return run(cmd, new byte[0], timeout, MAX_BYTES);
    }

    public static ExecResult run(List<String> cmd, byte[] stdin, Duration timeout) {
        return run(cmd, stdin, timeout, MAX_TEXT);
    }

    private static ExecResult run(List<String> cmd, byte[] stdin, Duration timeout, int cap) {
        long start = System.nanoTime();
        try {
            Process p = new ProcessBuilder(cmd).start();
            // Text output keeps its start and its end: a build's error summary comes last (LIMITATIONS 25).
            var out = new Capture(p.getInputStream(), cap, cap == MAX_TEXT);
            var err = new Capture(p.getErrorStream(), MAX_TEXT, true);
            Thread to = Thread.ofVirtual().start(out);
            Thread te = Thread.ofVirtual().start(err);
            try (OutputStream in = p.getOutputStream()) {
                in.write(stdin);
            }
            boolean finished = p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                p.waitFor(5, TimeUnit.SECONDS);
            }
            to.join();
            te.join();
            long ms = (System.nanoTime() - start) / 1_000_000;
            return new ExecResult(
                    finished ? p.exitValue() : -1,
                    out.bytes(),
                    err.text(),
                    !finished,
                    out.truncated || err.truncated,
                    ms);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    /**
     * Reads a stream up to a cap. Binary output (tar streams, bundles) keeps only its start, since a cut stream
     * is unusable either way and {@code truncated} says so. Text output keeps the first and the last half of the
     * cap with a marker between them, so that what a long build prints at the end (its errors) is not lost.
     */
    static final class Capture implements Runnable {
        static final byte[] MARKER =
                "\n[... output truncated by the sandbox: middle omitted ...]\n".getBytes(StandardCharsets.UTF_8);
        private final InputStream in;
        private final int cap;
        private final boolean keepTail;
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        private final byte[] tail;
        private long tailWritten;
        private volatile boolean truncated;

        Capture(InputStream in, int cap, boolean keepTail) {
            this.in = in;
            this.cap = cap;
            this.keepTail = keepTail;
            this.tail = keepTail ? new byte[cap / 2] : new byte[0];
        }

        @Override
        public void run() {
            byte[] chunk = new byte[8192];
            int headCap = keepTail ? cap - tail.length : cap;
            try {
                int n;
                while ((n = in.read(chunk)) > 0) {
                    int room = headCap - buf.size();
                    int toHead = Math.max(0, Math.min(n, room));
                    buf.write(chunk, 0, toHead);
                    if (n > toHead) {
                        if (keepTail) {
                            for (int i = toHead; i < n; i++) {
                                tail[(int) (tailWritten++ % tail.length)] = chunk[i];
                            }
                            truncated |= tailWritten > tail.length;
                        } else {
                            truncated = true;
                        }
                    }
                }
            } catch (IOException e) {
                truncated = true;
            }
        }

        byte[] bytes() {
            if (tailWritten == 0) {
                return buf.toByteArray();
            }
            var all = new ByteArrayOutputStream();
            all.writeBytes(buf.toByteArray());
            if (tailWritten > tail.length) {
                all.writeBytes(MARKER);
                int start = (int) (tailWritten % tail.length);
                all.write(tail, start, tail.length - start);
                all.write(tail, 0, start);
            } else {
                all.write(tail, 0, (int) tailWritten);
            }
            return all.toByteArray();
        }

        String text() {
            return new String(bytes(), StandardCharsets.UTF_8);
        }
    }
}
