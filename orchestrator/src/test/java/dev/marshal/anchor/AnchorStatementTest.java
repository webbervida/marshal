package dev.marshal.anchor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.marshal.util.Hashing;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AnchorStatementTest {

    final AnchorStatement s =
            new AnchorStatement("run-1", 3, Hashing.sha256("x"), Instant.parse("2026-12-03T10:00:00.123Z"));

    @Test
    void canonicalFormIsSortedCompactAndRoundTrips() {
        String text = new String(s.canonicalBytes(), StandardCharsets.UTF_8);
        assertThat(text)
                .isEqualTo("{\"at\":\"2026-12-03T10:00:00Z\",\"head_hash\":\"" + s.headHash()
                        + "\",\"run_id\":\"run-1\",\"seq\":3}");
        assertThat(AnchorStatement.parse(s.canonicalBytes())).isEqualTo(s);
    }

    @Test
    void nonCanonicalStatementsAreRefused() {
        byte[] spaced = new String(s.canonicalBytes(), StandardCharsets.UTF_8)
                .replace(",", ", ")
                .getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> AnchorStatement.parse(spaced)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void runIdsMustBeSafeAsRefsAndPaths() {
        for (String bad : new String[] {"../x", "a/b", "a b", ".hidden", "x.lock", "a..b", ""}) {
            assertThatThrownBy(() -> AnchorStatement.requireAnchorableRunId(bad))
                    .as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(AnchorStatement.requireAnchorableRunId("run-2026.12_03")).isEqualTo("run-2026.12_03");
    }
}
