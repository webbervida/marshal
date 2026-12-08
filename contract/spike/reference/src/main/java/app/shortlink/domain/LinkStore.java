package app.shortlink.domain;

import java.util.Optional;

public interface LinkStore {
    /** @return false if the code is taken */
    boolean insert(Link link);

    Optional<Link> find(String code);
}
