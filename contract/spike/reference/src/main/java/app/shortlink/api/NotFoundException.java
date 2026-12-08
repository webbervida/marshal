package app.shortlink.api;

public class NotFoundException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public NotFoundException(String m) {
        super(m);
    }
}
