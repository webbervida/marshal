package dev.marshal.store;

/** Stored data failed an integrity check on read. Never returned as data; always thrown. */
public final class IntegrityException extends RuntimeException {
    public IntegrityException(String message) {
        super(message);
    }
}
