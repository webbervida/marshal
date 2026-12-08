package app.shortlink.domain;

import java.util.Objects;

/** Outcome of a create: the link, and whether it was newly created (false for an idempotent replay). */
public record CreateLinkResult(Link link, boolean created) {
    public CreateLinkResult {
        Objects.requireNonNull(link, "link");
    }
}
