package app.shortlink.domain;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Optional;
import java.util.regex.Pattern;

public final class LinkService {
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final Pattern ALIAS = Pattern.compile("[A-Za-z0-9_-]{3,32}");
    private final LinkStore store;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public LinkService(LinkStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public Link create(String owner, String url, String alias) {
        validateUrl(url);
        if (alias != null) {
            if (!ALIAS.matcher(alias).matches()) {
                throw new InvalidInputException("alias must be 3-32 characters of [A-Za-z0-9_-]");
            }
            Link link = new Link(alias, owner, url, clock.instant());
            if (!store.insert(link)) {
                throw new ConflictException("alias already in use");
            }
            return link;
        }
        for (int i = 0; i < 5; i++) {
            Link link = new Link(randomCode(), owner, url, clock.instant());
            if (store.insert(link)) {
                return link;
            }
        }
        throw new IllegalStateException("could not allocate a unique code");
    }

    public Optional<Link> resolve(String code) {
        return store.find(code);
    }

    private static void validateUrl(String url) {
        if (url == null || url.length() > 2048) {
            throw new InvalidInputException("url is required and at most 2048 characters");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new InvalidInputException("url is not a valid URI");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")) || uri.getHost() == null) {
            throw new InvalidInputException("url must be an absolute http or https URL");
        }
    }

    private String randomCode() {
        StringBuilder sb = new StringBuilder(7);
        for (int i = 0; i < 7; i++) {
            sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
