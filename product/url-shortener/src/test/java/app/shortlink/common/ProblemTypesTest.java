package app.shortlink.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;

class ProblemTypesTest {

    @Test
    void slugsForStatuses() {
        assertEquals("bad-request", ProblemTypes.slugFor(400));
        assertEquals("unauthorized", ProblemTypes.slugFor(401));
        assertEquals("forbidden", ProblemTypes.slugFor(403));
        assertEquals("not-found", ProblemTypes.slugFor(404));
        assertEquals("method-not-allowed", ProblemTypes.slugFor(405));
        assertEquals("unsupported-media-type", ProblemTypes.slugFor(415));
        assertEquals("rate-limited", ProblemTypes.slugFor(429));
        assertEquals("internal-error", ProblemTypes.slugFor(500));
        assertEquals("unavailable", ProblemTypes.slugFor(503));
        assertEquals("http-599", ProblemTypes.slugFor(599));
    }

    @Test
    void completeFillsMissingTypeAndTitleOnly() {
        ProblemDetail blank = ProblemDetail.forStatus(405);
        ProblemTypes.complete(blank, 405);
        assertEquals(URI.create("urn:shortlink:problem:method-not-allowed"), blank.getType());
        assertEquals("Method Not Allowed", blank.getTitle());

        ProblemDetail specific = ProblemDetail.forStatus(409);
        specific.setType(URI.create("urn:shortlink:problem:alias-taken"));
        specific.setTitle("Alias taken");
        ProblemTypes.complete(specific, 409);
        assertEquals(URI.create("urn:shortlink:problem:alias-taken"), specific.getType());
        assertEquals("Alias taken", specific.getTitle());
    }
}
