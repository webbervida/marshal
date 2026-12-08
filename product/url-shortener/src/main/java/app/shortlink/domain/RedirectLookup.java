package app.shortlink.domain;

import java.util.Optional;

/** Port: read-mostly link lookup for the public redirect (may be served from a local cache). */
public interface RedirectLookup {

    /** The link with this code, or empty when unknown. Unknown codes are never remembered. */
    Optional<Link> find(String code);

    /** Forgets any locally remembered state for this code, so the next {@link #find} reads the store. */
    void evict(String code);
}
