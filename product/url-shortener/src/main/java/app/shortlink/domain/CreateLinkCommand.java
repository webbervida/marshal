package app.shortlink.domain;

/**
 * Raw create input as received from the client. All fields may be null; {@link LinkService} validates them, so
 * parse errors become {@link InvalidInputException} (400).
 */
public record CreateLinkCommand(String url, String alias, String expiresAt, String campaign) {

    /** A command without campaign. */
    public CreateLinkCommand(String url, String alias, String expiresAt) {
        this(url, alias, expiresAt, null);
    }
}
