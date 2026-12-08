package dev.marshal.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProcTest {

    @Test
    void stdinIsDeliveredAndStdoutAndStderrAreCapturedSeparately() {
        ProcResult r = Proc.of("sh", "-c", "cat; echo oops >&2; exit 3")
                .withStdin("hello".getBytes())
                .run();

        assertThat(r.exitCode()).isEqualTo(3);
        assertThat(r.stdoutText()).isEqualTo("hello");
        assertThat(r.stderr()).isEqualTo("oops\n");
    }

    @Test
    void runCheckedReportsTheExitCodeAndStderr() {
        assertThatThrownBy(() -> Proc.of("sh", "-c", "echo bad key >&2; exit 2").runChecked())
                .isInstanceOf(ProcException.class)
                .hasMessageContaining("exited 2")
                .hasMessageContaining("bad key");
    }

    @Test
    void aProcessThatOutlivesItsTimeoutIsKilledAndReported() {
        assertThatThrownBy(() -> Proc.of("sleep", "10")
                        .withTimeout(Duration.ofMillis(200))
                        .run())
                .isInstanceOf(ProcException.class)
                .hasMessageContaining("timed out");
    }

    @Test
    void largeOutputOnBothStreamsCannotDeadlock() {
        ProcResult r = Proc.of("sh", "-c", "head -c 1000000 /dev/zero; head -c 1000000 /dev/zero >&2")
                .run();

        assertThat(r.stdout()).hasSize(1_000_000);
        assertThat(r.stderr()).hasSize(1_000_000);
    }

    @Test
    void aMissingProgramIsAProcException() {
        assertThatThrownBy(() -> Proc.of("marshal-no-such-program").run()).isInstanceOf(ProcException.class);
    }

    @Test
    void theDatabaseUrlIsNeverDefaulted() {
        assertThatThrownBy(() -> DatabaseEnv.from(Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MARSHAL_DB");
        assertThat(DatabaseEnv.from(Map.of("MARSHAL_DB", "jdbc:postgresql://localhost/x")))
                .isNotNull();
    }
}
