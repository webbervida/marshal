package dev.marshal.sandbox;

import java.nio.charset.StandardCharsets;

/**
 * Outcome of one command. Output is capped; {@code truncated} says whether it was cut.
 *
 * @param out raw stdout bytes (binary-safe, e.g. for tar streams and git bundles)
 */
@SuppressWarnings("ArrayRecordComponent") // arrays are payload bytes; record equality is never used
public record ExecResult(int exitCode, byte[] out, String stderr, boolean timedOut, boolean truncated, long millis) {

    public boolean ok() {
        return exitCode == 0 && !timedOut;
    }

    public String stdout() {
        return new String(out, StandardCharsets.UTF_8);
    }

    public byte[] bytes() {
        return out;
    }
}
