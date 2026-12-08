package app.shortlink.domain;

/** The link belongs to another owner. Mapped to 403. */
public class NotOwnerException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public NotOwnerException() {
        super("The link belongs to another owner");
    }
}
