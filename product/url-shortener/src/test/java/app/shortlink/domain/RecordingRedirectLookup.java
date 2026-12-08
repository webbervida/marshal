package app.shortlink.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** {@link RedirectLookup} fake backed by a map; records lookups and evictions. */
final class RecordingRedirectLookup implements RedirectLookup {

    final Map<String, Link> links = new HashMap<>();
    final List<String> found = new ArrayList<>();
    final List<String> evicted = new ArrayList<>();

    void put(Link link) {
        links.put(link.code(), link);
    }

    @Override
    public Optional<Link> find(String code) {
        found.add(code);
        return Optional.ofNullable(links.get(code));
    }

    @Override
    public void evict(String code) {
        evicted.add(code);
    }
}
