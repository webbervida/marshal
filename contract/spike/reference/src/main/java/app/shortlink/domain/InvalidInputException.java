package app.shortlink.domain;

public class InvalidInputException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public InvalidInputException(String m) {
        super(m);
    }
}
