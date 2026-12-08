package app.shortlink.review;

import static org.junit.jupiter.api.Assertions.assertEquals;

import app.shortlink.domain.ReferrerHost;
import org.junit.jupiter.api.Test;

class ReferrerHostReviewTest {

    /** Browsers send '|' unescaped in query strings; the host must still be recorded. */
    @Test
    void hostIsKeptWhenQueryHasUnescapedPipe() {
        assertEquals("news.example.com", ReferrerHost.of("https://news.example.com/a?ids=1|2"));
    }
}
