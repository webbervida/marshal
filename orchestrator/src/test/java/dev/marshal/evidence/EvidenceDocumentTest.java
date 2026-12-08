package dev.marshal.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.metrics.RunHistory;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.store.VerifyReport;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class EvidenceDocumentTest {

    static final String HOSTILE = "<script>alert(1)</script><img src=https://evil.example/x.png>\u202E";

    static String render() {
        dev.marshal.metrics.EvidenceFixture f = dev.marshal.metrics.EvidenceFixture.withHostilePayloads(HOSTILE);
        RunHistory h = f.history();
        InMemoryEventLog log = f.log();
        return EvidenceDocument.render(
                List.of(h), Map.of(h.runId(), log.verify(h.runId())), Instant.parse("2026-12-03T00:00:00Z"));
    }

    @Test
    void agentWrittenContentIsEscapedEverywhere() {
        String html = render();
        assertThat(html).doesNotContain("<script").doesNotContain("<img").doesNotContain("\u202E");
        assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
    }

    @Test
    void referencesNothingOutsideTheFile() {
        String html = render();
        // Every '<' from data is escaped, so each tag matched here was written by this package, and it
        // always double-quotes attribute values.
        var tags = Pattern.compile("<[A-Za-z][^>]*>").matcher(html);
        var attr = Pattern.compile("([A-Za-z:-]+)=\"([^\"]*)\"");
        while (tags.find()) {
            var a = attr.matcher(tags.group());
            while (a.find()) {
                boolean linking = List.of("src", "href", "xlink:href", "action")
                        .contains(a.group(1).toLowerCase());
                assertThat(linking && a.group(2).matches("(?i)\\s*(https?:|//).*"))
                        .as(tags.group())
                        .isFalse();
            }
        }
        assertThat(Pattern.compile("(?i)url\\(\\s*['\"]?(https?:|//)")
                        .matcher(html)
                        .find())
                .isFalse();
        assertThat(html).contains("Content-Security-Policy").contains("default-src &#39;none&#39;");
    }

    @Test
    void containsEverySectionAndTheChainStatus() {
        String html = render();
        assertThat(html)
                .contains(
                        "<svg",
                        "Timeline",
                        "Attempts",
                        "Approvals",
                        "Gate results",
                        "Policy and tamper attempts",
                        "Metrics",
                        "Raw event log",
                        "<details",
                        "intact (",
                        "SEC-03",
                        "holdout tests failed 2",
                        "granted by human:will");
    }

    @Test
    void aBrokenChainIsShownWithItsBreak() {
        String text = EvidenceDocument.chain(
                new VerifyReport.Broken("r1", 4, 5, VerifyReport.Reason.HASH_MISMATCH, "edited"));
        assertThat(text).isEqualTo("BROKEN at seq 5: HASH_MISMATCH (edited); first 4 events intact");
    }

    @Test
    void outputIsDeterministic() {
        assertThat(render()).isEqualTo(render());
    }
}
