package dev.marshal.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** A long build's errors come last; the capture must not drop them (LIMITATIONS 25). */
class CaptureTest {

    private static String capture(String s, int cap, boolean keepTail) {
        var c = new DockerSandbox.Capture(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)), cap, keepTail);
        c.run();
        return c.text();
    }

    @Test
    void textOverTheCapKeepsItsStartAndItsEnd() {
        String log = "[INFO] start\n" + "[INFO] test output line\n".repeat(50_000) + "[ERROR] the real cause\n";
        String text = capture(log, 64 * 1024, true);
        assertThat(text).startsWith("[INFO] start").endsWith("[ERROR] the real cause\n");
        assertThat(text).contains("middle omitted");
        assertThat(text.length()).isLessThanOrEqualTo(64 * 1024 + 100);
    }

    @Test
    void textUnderTheCapIsUnchanged() {
        String log = "[INFO] a\n[ERROR] b\n";
        assertThat(capture(log, 64 * 1024, true)).isEqualTo(log);
        String mid = "x".repeat(40 * 1024); // past the head half, under the cap: no gap, no marker
        assertThat(capture(mid, 64 * 1024, true)).isEqualTo(mid);
    }

    @Test
    void binaryOutputKeepsOnlyItsStart() {
        String s = "a".repeat(1000) + "b".repeat(1000);
        assertThat(capture(s, 1000, false)).isEqualTo("a".repeat(1000));
    }
}
