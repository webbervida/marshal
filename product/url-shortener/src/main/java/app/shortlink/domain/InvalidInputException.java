package app.shortlink.domain;

/** Client input breaks a rule (url, alias, expiresAt). Mapped to 400. Messages never echo the input. */
public class InvalidInputException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public InvalidInputException(String detail) {
        super(detail);
    }
}
