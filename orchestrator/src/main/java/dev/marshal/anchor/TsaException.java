package dev.marshal.anchor;

/** A timestamp could not be obtained or did not verify. */
public final class TsaException extends RuntimeException {
    public TsaException(String message) {
        super(message);
    }

    public TsaException(String message, Throwable cause) {
        super(message, cause);
    }
}
