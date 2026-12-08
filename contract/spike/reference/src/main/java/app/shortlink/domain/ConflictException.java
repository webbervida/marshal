package app.shortlink.domain;

public class ConflictException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ConflictException(String m) {
        super(m);
    }
}
