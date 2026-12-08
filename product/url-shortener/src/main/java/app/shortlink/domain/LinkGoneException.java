package app.shortlink.domain;

import java.util.Objects;

/** The link exists but can no longer be followed. Mapped to 410. */
public class LinkGoneException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** Why the link is gone. */
    public enum Reason {
        EXPIRED,
        DISABLED
    }

    private final Reason reason;

    public LinkGoneException(Reason reason) {
        super(
                Objects.requireNonNull(reason, "reason") == Reason.EXPIRED
                        ? "This link has expired"
                        : "This link has been disabled");
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
