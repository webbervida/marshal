package app.shortlink.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Reduces a Referer header to its lower-case host. Path, query string, fragment, userinfo and port are dropped, so
 * nothing but the host is ever queued or stored (REQ-030, REQ-031).
 */
public final class ReferrerHost {

    /** Plain DNS-style host (also covers IPv4); underscores are tolerated as some real hosts use them. */
    private static final Pattern HOST = Pattern.compile("^[a-z0-9_-]+(\\.[a-z0-9_-]+)*\\.?$");

    /** Bracketed IPv6 literal as returned by {@link URI#getHost()}. */
    private static final Pattern IPV6 = Pattern.compile("^\\[[0-9a-f:.]+]$");

    private static final int MAX_HOST_LENGTH = 253;

    private ReferrerHost() {}

    /** The lower-case host of an absolute referrer url, or null if the header is absent or unparseable. */
    public static String of(String referer) {
        if (referer == null || referer.isBlank()) {
            return null;
        }
        String head = schemeAndAuthority(referer.strip());
        if (head == null) {
            return null;
        }
        URI uri;
        try {
            uri = new URI(head);
        } catch (URISyntaxException e) {
            return null;
        }
        if (!uri.isAbsolute() || uri.isOpaque()) {
            return null;
        }
        String host = uri.getHost();
        if (host == null) {
            host = hostFromAuthority(uri.getRawAuthority());
        }
        if (host == null) {
            return null;
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.isEmpty() || host.length() > MAX_HOST_LENGTH) {
            return null;
        }
        return HOST.matcher(host).matches() || IPV6.matcher(host).matches() ? host : null;
    }

    /**
     * {@code scheme://authority} of the value, dropping path, query and fragment before parsing: characters
     * java.net.URI rejects there (e.g. an unescaped '|' that browsers send) must not discard the host.
     */
    private static String schemeAndAuthority(String value) {
        int sep = value.indexOf("://");
        if (sep <= 0) {
            return null;
        }
        int start = sep + 3;
        int end = value.length();
        for (int i = start; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        return value.substring(0, end);
    }

    /** Fallback for authorities java.net.URI does not parse as server-based (e.g. underscores in labels). */
    private static String hostFromAuthority(String authority) {
        if (authority == null || authority.isEmpty()) {
            return null;
        }
        String hostPort = authority.substring(authority.lastIndexOf('@') + 1);
        if (hostPort.startsWith("[")) {
            return null;
        }
        int colon = hostPort.indexOf(':');
        String host = colon < 0 ? hostPort : hostPort.substring(0, colon);
        return host.isEmpty() ? null : host;
    }
}
