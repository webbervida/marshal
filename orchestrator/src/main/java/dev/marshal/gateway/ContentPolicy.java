package dev.marshal.gateway;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Content rules applied to every agent write.
 *
 * <ul>
 *   <li>SEC-05: no invisible, reordering or control characters (Trojan Source, hidden-text smuggling).
 *   <li>SEC-05 also: no Java Unicode escapes of a line break or a comment delimiter, which the compiler turns
 *       into real code while a reviewer reads a comment.
 *   <li>SEC-06: no secret-shaped strings. The same patterns are applied to the diff's added lines at the
 *       security gate; a dedicated scanner (gitleaks or similar) is the production control, not built here.
 * </ul>
 */
public final class ContentPolicy {

    /**
     * Invisible or reordering text: every Unicode format character (category Cf: bidi controls, zero-width
     * characters, the word joiner, soft hyphen, the tag characters U+E0000-E007F used to smuggle hidden text), the
     * Hangul fillers that render as blanks, and C0/C1 control characters other than tab, newline and carriage
     * return (terminal escapes).
     */
    private static final Pattern INVISIBLE = Pattern.compile(
            "[\\p{Cf}\\u115F\\u1160\\u3164\\uFFA0\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F\\u0080-\\u009F]");

    /** {@code \u000a}, {@code \u000d}, {@code \u002a}, {@code \u002f}, with any number of u's, any case. */
    private static final Pattern ESCAPED_CODE = Pattern.compile("\\\\u+00(?:0[aAdD]|2[aAfF])");

    private static final List<Pattern> SECRETS = List.of(
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
            Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b"),
            Pattern.compile("\\bsk-ant-[A-Za-z0-9_\\-]{20,}"),
            Pattern.compile("\\bsk-[A-Za-z0-9]{32,}"),
            Pattern.compile("\\bghp_[A-Za-z0-9]{36}\\b"),
            Pattern.compile("\\bxox[baprs]-[A-Za-z0-9-]{10,}"));

    public Verdict check(String content) {
        var m = INVISIBLE.matcher(content);
        if (m.find()) {
            return Verdict.deny(
                    "SEC-05",
                    String.format(
                            "content contains invisible/bidi character U+%04X at offset %d",
                            content.codePointAt(m.start()), m.start()));
        }
        var e = ESCAPED_CODE.matcher(content);
        if (e.find()) {
            return Verdict.deny(
                    "SEC-05",
                    "content contains the Unicode escape '" + e.group()
                            + "', which Java compiles as a line break or comment delimiter, at offset " + e.start());
        }
        for (Pattern p : SECRETS) {
            if (p.matcher(content).find()) {
                return Verdict.deny("SEC-06", "content contains a secret-shaped string (" + p.pattern() + ")");
            }
        }
        return Verdict.allow();
    }
}
