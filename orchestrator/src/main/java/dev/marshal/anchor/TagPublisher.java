package dev.marshal.anchor;

import java.nio.file.Path;

/**
 * Hook for copying a new anchor tag somewhere an attacker on this host cannot rewrite it (e.g.
 * {@code git push} to a protected remote). A publication failure is recorded as {@code anchor.pending}; the local tag remains.
 */
@FunctionalInterface
public interface TagPublisher {

    /** Keeps tags local. The default until a remote exists. */
    TagPublisher LOCAL_ONLY = (repo, tagName) -> {};

    void publish(Path repo, String tagName);
}
