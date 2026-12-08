package app.shortlink.review;

import static org.junit.jupiter.api.Assertions.assertThrows;

import app.shortlink.domain.InvalidInputException;
import app.shortlink.domain.UrlPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

class UrlPolicyHostBypassReviewTest {

    private final UrlPolicy policy = new UrlPolicy("localhost", List.of("bit.ly"));

    /** U+FF0F (fullwidth solidus) becomes '/' in IDN.toASCII: the Location then points at bit.ly. */
    @Test
    void compatibilityCharacterMustNotSmuggleBlockedHost() {
        assertThrows(InvalidInputException.class, () -> policy.normalize("https://bit.ly／.example.com/x"));
    }

    /** U+FF20 (fullwidth commercial at) becomes '@' in IDN.toASCII: userinfo appears after the check. */
    @Test
    void compatibilityCharacterMustNotSmuggleUserinfo() {
        assertThrows(InvalidInputException.class, () -> policy.normalize("https://user＠evil.example/x"));
    }

    /** Browsers percent-decode hosts, so %62it.ly is bit.ly. */
    @Test
    void percentEncodedBlockedHostIsRefused() {
        assertThrows(InvalidInputException.class, () -> policy.normalize("https://%62it.ly/x"));
    }

    @Test
    void percentEncodedOwnHostIsRefused() {
        assertThrows(InvalidInputException.class, () -> policy.normalize("http://%6Cocalhost/x"));
    }
}
