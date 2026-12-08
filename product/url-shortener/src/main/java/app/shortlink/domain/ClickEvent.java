package app.shortlink.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * One recorded click, already privacy-reduced: no IP (only the salted visitor hash), no query string (only the
 * referrer host, null when absent or unparseable).
 */
public record ClickEvent(
        String code, Instant clickedAt, String referrerHost, UserAgentClass userAgentClass, String visitorHash) {
    public ClickEvent {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(clickedAt, "clickedAt");
        Objects.requireNonNull(userAgentClass, "userAgentClass");
        Objects.requireNonNull(visitorHash, "visitorHash");
    }
}
