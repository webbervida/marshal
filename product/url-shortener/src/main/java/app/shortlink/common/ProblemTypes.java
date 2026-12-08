package app.shortlink.common;

import java.net.URI;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** The {@code urn:shortlink:problem:<slug>} types used by every error response. */
public final class ProblemTypes {

    static final String PREFIX = "urn:shortlink:problem:";
    private static final URI ABOUT_BLANK = URI.create("about:blank");

    private ProblemTypes() {}

    public static URI type(String slug) {
        return URI.create(PREFIX + slug);
    }

    /** Default slug for a status without a more specific one, e.g. 405 -> method-not-allowed, 503 -> unavailable. */
    public static String slugFor(int status) {
        return switch (status) {
            case 400 -> "bad-request";
            case 401 -> "unauthorized";
            case 403 -> "forbidden";
            case 404 -> "not-found";
            case 429 -> "rate-limited";
            case 500 -> "internal-error";
            case 503 -> "unavailable";
            default -> {
                HttpStatus known = HttpStatus.resolve(status);
                yield known == null
                        ? "http-" + status
                        : known.name().toLowerCase(Locale.ROOT).replace('_', '-');
            }
        };
    }

    /** Default title for a status: its reason phrase, or "Error". */
    public static String titleFor(int status) {
        HttpStatus known = HttpStatus.resolve(status);
        return known == null ? "Error" : known.getReasonPhrase();
    }

    /** Fills in type (when missing or about:blank) and title (when missing) from the status. */
    public static ProblemDetail complete(ProblemDetail pd, int status) {
        if (pd.getType() == null || ABOUT_BLANK.equals(pd.getType())) {
            pd.setType(type(slugFor(status)));
        }
        if (pd.getTitle() == null) {
            pd.setTitle(titleFor(status));
        }
        return pd;
    }
}
