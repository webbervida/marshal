package dev.marshal.host;

/** An external tool could not be started, timed out, or (via {@link Proc#runChecked}) failed. */
public final class ProcException extends RuntimeException {
    public ProcException(String message) {
        super(message);
    }

    public ProcException(String message, Throwable cause) {
        super(message, cause);
    }
}
