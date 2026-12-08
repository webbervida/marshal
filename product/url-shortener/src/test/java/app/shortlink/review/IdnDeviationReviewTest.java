package app.shortlink.review;

import static org.junit.jupiter.api.Assertions.assertTrue;

import app.shortlink.domain.InvalidInputException;
import app.shortlink.domain.UrlPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

class IdnDeviationReviewTest {

    private final UrlPolicy policy = new UrlPolicy("localhost", List.of("bit.ly"));

    /**
     * Browsers (UTS 46, non-transitional) resolve faß.de as xn--fa-hia.de; fass.de is a different registrable domain.
     * Converting correctly or refusing the url are both acceptable; silently retargeting it is not.
     */
    @Test
    void sharpSHostIsNotRetargetedToAnotherDomain() {
        String result;
        try {
            result = policy.normalize("https://faß.de/x");
        } catch (InvalidInputException refused) {
            return;
        }
        assertTrue("https://xn--fa-hia.de/x".equals(result), "stored target: " + result);
    }
}
