package dev.marshal.host;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * An immutable description of one external process run: argv, stdin bytes, extra environment,
 * working directory and a hard timeout. Never involves a shell.
 *
 * <p>stdin is written and closed, and stdout and stderr are drained concurrently, so a chatty
 * process cannot deadlock against a full pipe. A process that outlives its timeout is destroyed
 * forcibly and reported as a {@link ProcException}.
 */
@SuppressWarnings("ArrayRecordComponent") // arrays are payload bytes; record equality is never used
public record Proc(List<String> argv, byte[] stdin, Map<String, String> env, Path dir, Duration timeout) {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    public Proc {
        argv = List.copyOf(argv);
        if (argv.isEmpty()) {
            throw new IllegalArgumentException("argv must not be empty");
        }
        stdin = stdin == null ? new byte[0] : stdin.clone();
        env = Map.copyOf(env);
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }
    }

    /** A run of {@code argv} with empty stdin, inherited environment and the default timeout. */
    public static Proc of(List<String> argv) {
        return new Proc(argv, null, Map.of(), null, DEFAULT_TIMEOUT);
    }

    public static Proc of(String... argv) {
        return of(List.of(argv));
    }

    @Override
    public byte[] stdin() {
        return stdin.clone();
    }

    public Proc withStdin(byte[] bytes) {
        return new Proc(argv, bytes, env, dir, timeout);
    }

    /** Adds (or overrides) one environment variable on top of the inherited environment. */
    public Proc withEnv(String name, String value) {
        Map<String, String> merged = new HashMap<>(env);
        merged.put(name, value);
        return new Proc(argv, stdin, merged, dir, timeout);
    }

    public Proc withDir(Path workingDir) {
        return new Proc(argv, stdin, env, workingDir, timeout);
    }

    public Proc withTimeout(Duration limit) {
        return new Proc(argv, stdin, env, dir, limit);
    }

    /**
     * Runs the process to completion and returns its exit code and output, whatever the exit code.
     *
     * @throws ProcException if the program cannot be started or exceeds the timeout
     */
    public ProcResult run() {
        ProcessBuilder pb = new ProcessBuilder(argv);
        pb.environment().putAll(env);
        if (dir != null) {
            pb.directory(dir.toFile());
        }
        Process process;
        try {
            process = pb.start();
        } catch (IOException e) {
            throw new ProcException("cannot start " + argv.getFirst() + ": " + e.getMessage(), e);
        }
        try (ExecutorService io = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<byte[]> out = io.submit(() -> readAll(process.getInputStream()));
            Future<byte[]> err = io.submit(() -> readAll(process.getErrorStream()));
            // Fire-and-forget: writeAndClose swallows its only expected failure (broken pipe).
            Future<Void> unused = io.submit(() -> writeAndClose(process.getOutputStream(), stdin));
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                throw new ProcException(argv.getFirst() + " timed out after " + timeout + ": " + argv);
            }
            return new ProcResult(process.exitValue(), out.get(), new String(err.get(), StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new ProcException("interrupted while running " + argv.getFirst(), e);
        } catch (ExecutionException e) {
            process.destroyForcibly();
            throw new ProcException("cannot read output of " + argv.getFirst() + ": " + e.getCause(), e.getCause());
        }
    }

    /**
     * Runs the process and requires exit code 0.
     *
     * @throws ProcException on a non-zero exit, carrying the captured stderr
     */
    public ProcResult runChecked() {
        ProcResult result = run();
        if (result.exitCode() != 0) {
            throw new ProcException(argv.getFirst() + " exited " + result.exitCode() + " (" + argv + "): "
                    + result.stderr().strip());
        }
        return result;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (in) {
            return in.readAllBytes();
        }
    }

    private static Void writeAndClose(OutputStream out, byte[] bytes) {
        try (out) {
            out.write(bytes);
        } catch (IOException e) {
            // Deliberately ignored: a process may exit without reading stdin (e.g. on a usage
            // error), which surfaces as a broken pipe here; its exit code and stderr say why.
        }
        return null;
    }
}
