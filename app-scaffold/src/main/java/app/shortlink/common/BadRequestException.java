package app.shortlink.common;

/** Thrown for client input that fails a business rule; mapped to a 400 Problem Details response. */
public class BadRequestException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public BadRequestException(String detail) {
        super(detail);
    }
}
