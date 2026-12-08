package dev.marshal.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The demo's human gate must fail closed: only an explicit answer decides. */
class DemoAnswerTest {

    @Test
    void onlyAnExplicitAnswerDecides() {
        assertThat(DemoCommand.parseAnswer("")).isNull();
        assertThat(DemoCommand.parseAnswer("   ")).isNull();
        assertThat(DemoCommand.parseAnswer("no")).isNull();
        assertThat(DemoCommand.parseAnswer("yes")).isNull();
        assertThat(DemoCommand.parseAnswer("really?")).isNull();
        assertThat(DemoCommand.parseAnswer("ok")).isNull();
    }

    @Test
    void approveQuitAndRejectWithItsReason() {
        assertThat(DemoCommand.parseAnswer("a")).isEqualTo("a");
        assertThat(DemoCommand.parseAnswer(" Approve ")).isEqualTo("a");
        assertThat(DemoCommand.parseAnswer("q")).isEqualTo("q");
        assertThat(DemoCommand.parseAnswer("r Show the N-1 check in DESIGN.md"))
                .isEqualTo("r Show the N-1 check in DESIGN.md");
        assertThat(DemoCommand.parseAnswer("reject")).isEqualTo("r ");
    }
}
