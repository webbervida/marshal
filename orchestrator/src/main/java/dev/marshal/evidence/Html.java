package dev.marshal.evidence;

/**
 * An append-only HTML writer that escapes every value by default.
 *
 * <p>Invariant: data reaches the output only through {@link #text}, {@link #el} or attribute
 * values, all of which are escaped. Tag and attribute names, and {@link #markup} arguments, must be
 * string literals in this package's code; nothing read from the event log is ever passed to them.
 * Payloads are agent-written and untrusted.
 */
final class Html {

    private final StringBuilder out = new StringBuilder(64 * 1024);

    /**
     * Escapes the five HTML-significant characters, replaces control characters with U+FFFD, and
     * renders bidirectional-override and zero-width characters as visible {@code [U+XXXX]} markers
     * so agent-written text cannot visually reorder or hide content (Trojan Source).
     */
    static String escape(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&#39;");
                case '\n', '\t' -> b.append(c);
                default -> {
                    if (invisible(c)) {
                        b.append(String.format("[U+%04X]", (int) c));
                    } else if (Character.isISOControl(c)) {
                        b.append('�');
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.toString();
    }

    private static boolean invisible(char c) {
        return (c >= '\u200b' && c <= '\u200f')
                || (c >= '\u202a' && c <= '\u202e')
                || (c >= '\u2066' && c <= '\u2069')
                || c == '\ufeff'
                || c == '\u061c';
    }

    /** Appends trusted markup. Only ever called with literals from this package. */
    Html markup(String literal) {
        out.append(literal);
        return this;
    }

    Html text(Object value) {
        out.append(escape(value == null ? "" : value.toString()));
        return this;
    }

    /** Opens {@code tag} with attribute name/value pairs; values are escaped. */
    Html open(String tag, String... attrs) {
        if (attrs.length % 2 != 0) {
            throw new IllegalArgumentException("attributes come in name/value pairs");
        }
        out.append('<').append(tag);
        for (int i = 0; i < attrs.length; i += 2) {
            out.append(' ')
                    .append(attrs[i])
                    .append("=\"")
                    .append(escape(attrs[i + 1]))
                    .append('"');
        }
        out.append('>');
        return this;
    }

    Html close(String tag) {
        out.append("</").append(tag).append('>');
        return this;
    }

    /** {@code <tag attrs>escaped text</tag>}. */
    Html el(String tag, Object text, String... attrs) {
        return open(tag, attrs).text(text).close(tag);
    }

    /** A self-closing SVG element. */
    Html empty(String tag, String... attrs) {
        open(tag, attrs);
        out.setLength(out.length() - 1);
        out.append("/>");
        return this;
    }

    @Override
    public String toString() {
        return out.toString();
    }
}
