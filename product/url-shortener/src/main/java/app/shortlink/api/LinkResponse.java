package app.shortlink.api;

import app.shortlink.domain.Link;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {code, url, expiresAt, campaign?}; expiresAt is an ISO-8601 instant, or JSON null when the link never expires.
 * campaign is omitted (not null) when the link has none (ADR 0013).
 */
public record LinkResponse(
        String code,
        String url,
        String expiresAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String campaign) {

    static LinkResponse from(Link link) {
        return new LinkResponse(
                link.code(),
                link.url(),
                link.expiresAt() == null ? null : link.expiresAt().toString(),
                link.campaign());
    }
}
