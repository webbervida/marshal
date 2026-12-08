package app.shortlink.domain;

/** The route belongs to a feature that is switched off (ADR 0010). Mapped to 404, like an unknown route. */
public class FeatureDisabledException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public FeatureDisabledException() {
        super("Not found");
    }
}
