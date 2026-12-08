package app.shortlink.domain;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Validates a target url and returns its normalized form (REQ-007..REQ-012): present, absolute http/https, no
 * userinfo, at most {@value #MAX_LENGTH} characters before and after normalizing, host converted with {@link
 * IDN#toASCII(String)} (hosts with IDNA deviation characters ß, ẞ, ς, ZWJ, ZWNJ are refused, because IDNA2003 and
 * browsers convert them differently), lower-cased and re-validated as a plain DNS name/IPv4 (no '%', no delimiters smuggled in by
 * compatibility characters). Scheme is lower-cased; path, query and fragment are kept as submitted except that
 * non-ASCII characters are percent-encoded (UTF-8), so the stored url is a valid Location header value.
 *
 * <p>Hosts equal to a refused host (this service's public host, known shorteners) or a subdomain of one are refused.
 * Matching is case-insensitive and on label boundaries only: {@code www.bit.ly} is refused, {@code notbit.ly} is not.
 */
public final class UrlPolicy {

    public static final int MAX_LENGTH = 2048;

    /** A converted (ASCII, lower-case) host: DNS labels or IPv4, '_' tolerated, optional trailing dot. */
    private static final Pattern HOST = Pattern.compile("^[a-z0-9_-]+(\\.[a-z0-9_-]+)*\\.?$");

    /** Bracketed IPv6 literal (lower-cased). */
    private static final Pattern IPV6 = Pattern.compile("^\\[[0-9a-f:.]+]$");

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private final List<String> refusedHosts;

    /**
     * @param publicHost this service's own host (may be null or blank: none)
     * @param blockedHosts known shortener hosts (may be null: none)
     */
    public UrlPolicy(String publicHost, Collection<String> blockedHosts) {
        List<String> hosts = new ArrayList<>();
        addRefused(hosts, publicHost);
        if (blockedHosts != null) {
            blockedHosts.forEach(h -> addRefused(hosts, h));
        }
        this.refusedHosts = List.copyOf(hosts);
    }

    private static void addRefused(List<String> hosts, String host) {
        if (host == null || host.isBlank()) {
            return;
        }
        String canonical;
        try {
            canonical = canonicalHost(toAsciiHost(host.strip()));
        } catch (InvalidInputException e) {
            throw new IllegalArgumentException("invalid refused host in configuration", e);
        }
        if (!canonical.isEmpty()) {
            hosts.add(canonical);
        }
    }

    public String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidInputException("url is required");
        }
        if (raw.length() > MAX_LENGTH) {
            throw new InvalidInputException("url must be at most " + MAX_LENGTH + " characters");
        }
        URI uri;
        try {
            uri = new URI(raw);
        } catch (URISyntaxException e) {
            throw new InvalidInputException("url is not a valid absolute http or https url");
        }
        String scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new InvalidInputException("url must be an absolute http or https url");
        }
        if (uri.isOpaque()) {
            throw new InvalidInputException("url must be an absolute http or https url");
        }
        // Raw authority, because URI leaves getHost() null for non-ASCII (IDN) hosts.
        String authority = uri.getRawAuthority();
        if (authority == null || authority.isEmpty()) {
            throw new InvalidInputException("url must have a host");
        }
        if (uri.getRawUserInfo() != null || authority.indexOf('@') >= 0) {
            throw new InvalidInputException("url must not contain userinfo");
        }
        String normalized = scheme + "://" + normalizeAuthority(authority) + rest(uri);
        if (normalized.length() > MAX_LENGTH) {
            throw new InvalidInputException("url must be at most " + MAX_LENGTH + " characters");
        }
        return normalized;
    }

    private String normalizeAuthority(String authority) {
        String host;
        String port;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) {
                throw new InvalidInputException("url has an invalid host");
            }
            host = authority.substring(0, close + 1).toLowerCase(Locale.ROOT);
            if (!IPV6.matcher(host).matches()) {
                throw new InvalidInputException("url has an invalid host");
            }
            port = authority.substring(close + 1);
            if (!port.isEmpty() && !port.startsWith(":")) {
                throw new InvalidInputException("url has an invalid host");
            }
            port = port.isEmpty() ? null : port.substring(1);
        } else {
            int colon = authority.lastIndexOf(':');
            String rawHost = colon < 0 ? authority : authority.substring(0, colon);
            port = colon < 0 ? null : authority.substring(colon + 1);
            host = toAsciiHost(rawHost);
            if (isRefused(host)) {
                throw new InvalidInputException("url host is not allowed (own host or a known url shortener)");
            }
        }
        if (port != null && !port.isEmpty() && !isValidPort(port)) {
            throw new InvalidInputException("url has an invalid port (must be 1-65535)");
        }
        return port == null || port.isEmpty() ? host : host + ":" + port;
    }

    /** Digits only, value 1-65535; leading zeros are tolerated and long digit strings cannot overflow. */
    static boolean isValidPort(String port) {
        if (!port.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return false;
        }
        int start = 0;
        while (start < port.length() - 1 && port.charAt(start) == '0') {
            start++;
        }
        String digits = port.substring(start);
        if (digits.length() > 5) {
            return false;
        }
        int value = Integer.parseInt(digits);
        return value >= 1 && value <= 65535;
    }

    /** True if the host equals a refused host or is a subdomain of one (label-boundary suffix match). */
    private boolean isRefused(String asciiLowerHost) {
        String host = canonicalHost(asciiLowerHost);
        for (String refused : refusedHosts) {
            if (host.equals(refused) || host.endsWith("." + refused)) {
                return true;
            }
        }
        return false;
    }

    /** Lower-case host without trailing dots, so {@code bit.ly.} compares equal to {@code bit.ly}. */
    private static String canonicalHost(String host) {
        int end = host.length();
        while (end > 0 && host.charAt(end - 1) == '.') {
            end--;
        }
        return host.substring(0, end).toLowerCase(Locale.ROOT);
    }

    private static String toAsciiHost(String rawHost) {
        if (rawHost.isEmpty()) {
            throw new InvalidInputException("url must have a host");
        }
        if (hasDeviationCharacter(rawHost)) {
            throw new InvalidInputException("url host contains a character that browsers and this service would"
                    + " resolve to different domains (e.g. 'ß', 'ς', ZWJ/ZWNJ)");
        }
        String ascii;
        try {
            ascii = IDN.toASCII(rawHost, IDN.ALLOW_UNASSIGNED);
        } catch (IllegalArgumentException e) {
            throw new InvalidInputException("url has an invalid host");
        }
        if (ascii.isEmpty()) {
            throw new InvalidInputException("url must have a host");
        }
        String host = ascii.toLowerCase(Locale.ROOT);
        // IDN.toASCII maps compatibility characters (e.g. U+FF0F, U+FF20) to ASCII delimiters, and '%' is never
        // a valid host character: re-validate the converted host so nothing but a plain DNS name/IPv4 gets through.
        if (!HOST.matcher(host).matches()) {
            throw new InvalidInputException("url has an invalid host");
        }
        return host;
    }

    /**
     * True if the host contains an IDNA deviation character, raw or after NFKC. {@link IDN} implements IDNA2003, which
     * maps these (ß -> ss, ς -> σ, ZWJ/ZWNJ -> removed) while browsers (UTS 46 non-transitional) encode them, so the
     * stored url would point at a different registrable domain than the one submitted. U+1E9E (capital sharp s) is
     * included because UTS 46 maps it to ß while IDNA2003 maps it to ss.
     */
    static boolean hasDeviationCharacter(String host) {
        return containsDeviation(host) || containsDeviation(Normalizer.normalize(host, Normalizer.Form.NFKC));
    }

    private static boolean containsDeviation(String s) {
        return s.codePoints()
                .anyMatch(cp -> cp == 0x00DF || cp == 0x1E9E || cp == 0x03C2 || cp == 0x200C || cp == 0x200D);
    }

    /** Path, query and fragment as submitted, with non-ASCII characters percent-encoded as UTF-8. */
    private static String rest(URI uri) {
        StringBuilder sb = new StringBuilder();
        if (uri.getRawPath() != null) {
            sb.append(uri.getRawPath());
        }
        if (uri.getRawQuery() != null) {
            sb.append('?').append(uri.getRawQuery());
        }
        if (uri.getRawFragment() != null) {
            sb.append('#').append(uri.getRawFragment());
        }
        return encodeNonAscii(sb.toString());
    }

    static String encodeNonAscii(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp < 0x80) {
                out.append((char) cp);
            } else {
                for (byte b : new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8)) {
                    out.append('%').append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
                }
            }
        }
        return out.toString();
    }
}
