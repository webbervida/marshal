package dev.marshal.host;

import java.nio.charset.StandardCharsets;

/** What a finished process produced. {@code stdout} is raw bytes; {@code stderr} is UTF-8 text. */
@SuppressWarnings("ArrayRecordComponent") // arrays are payload bytes; record equality is never used
public record ProcResult(int exitCode, byte[] stdout, String stderr) {

    public ProcResult {
        stdout = stdout.clone();
    }

    @Override
    public byte[] stdout() {
        return stdout.clone();
    }

    public String stdoutText() {
        return new String(stdout, StandardCharsets.UTF_8);
    }

    public boolean succeeded() {
        return exitCode == 0;
    }
}
