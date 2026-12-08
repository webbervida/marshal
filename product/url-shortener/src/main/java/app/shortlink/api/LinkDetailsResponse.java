package app.shortlink.api;

import app.shortlink.domain.Link;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {code, url, expiresAt, disabled, campaign?}; expiresAt is JSON null when the link never expires. campaign is
 * omitted (not null) when the link has none or the feature is off (ADR 0013), so those payloads are unchanged.
 */
public record LinkDetailsResponse(
        String code,
        String url,
        String expiresAt,
        boolean disabled,
        @JsonInclude(JsonInclude.Include.NON_NULL) String campaign) {

    static LinkDetailsResponse from(Link link) {
        return new LinkDetailsResponse(
                link.code(),
                link.url(),
                link.expiresAt() == null ? null : link.expiresAt().toString(),
                link.disabled(),
                link.campaign());
    }
}
