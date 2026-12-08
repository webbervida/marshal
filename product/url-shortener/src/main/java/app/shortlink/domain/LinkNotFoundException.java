package app.shortlink.domain;

/** No link with the given code. Mapped to 404. */
public class LinkNotFoundException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public LinkNotFoundException() {
        super("No link with this code");
    }
}
