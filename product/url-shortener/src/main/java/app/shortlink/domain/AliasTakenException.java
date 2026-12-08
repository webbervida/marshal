package app.shortlink.domain;

/** The requested alias is already used by a link (of any owner). Mapped to 409. */
public class AliasTakenException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public AliasTakenException() {
        super("The alias is already taken");
    }
}
