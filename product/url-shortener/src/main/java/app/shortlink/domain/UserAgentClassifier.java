package app.shortlink.domain;

import java.util.List;
import java.util.Locale;

/**
 * Classifies a User-Agent header as {@code bot} (crawlers, spiders, link previewers), {@code browser} (a Mozilla-style
 * UA naming a common browser engine) or {@code other} (anything else, including missing or blank).
 */
public final class UserAgentClassifier {

    private static final List<String> BOT_TOKENS = List.of(
            "bot",
            "crawl",
            "spider",
            "slurp",
            "mediapartners",
            "facebookexternalhit",
            "embedly",
            "headless",
            "lighthouse",
            "archiver");

    private static final List<String> BROWSER_TOKENS = List.of(
            "chrome/",
            "chromium/",
            "firefox/",
            "safari/",
            "edg/",
            "edge/",
            "opr/",
            "opera",
            "msie ",
            "trident/",
            "gecko/",
            "applewebkit/");

    private UserAgentClassifier() {}

    public static UserAgentClass classify(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return UserAgentClass.OTHER;
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        if (containsAny(ua, BOT_TOKENS)) {
            return UserAgentClass.BOT;
        }
        if ((ua.startsWith("mozilla/") || ua.startsWith("opera/")) && containsAny(ua, BROWSER_TOKENS)) {
            return UserAgentClass.BROWSER;
        }
        return UserAgentClass.OTHER;
    }

    private static boolean containsAny(String ua, List<String> tokens) {
        for (String token : tokens) {
            if (ua.contains(token)) {
                return true;
            }
        }
        return false;
    }
}
