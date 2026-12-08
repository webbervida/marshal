package app.shortlink.domain;

/** Every generated code collided with an existing one, MAX_ATTEMPTS times in a row. Mapped to 503. */
public class CodeSpaceExhaustedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public CodeSpaceExhaustedException(int attempts) {
        super("Could not generate a free code after " + attempts + " attempts");
    }
}
