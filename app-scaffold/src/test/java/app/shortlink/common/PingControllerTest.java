package app.shortlink.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Style 1: plain unit test. No Spring context; a fixed Clock makes time deterministic. */
class PingControllerTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final PingController controller = new PingController(clock);

    @Test
    void returnsOkWithEchoAndTime() {
        var response = controller.ping("hi");
        assertThat(response.status()).isEqualTo("ok");
        assertThat(response.echo()).isEqualTo("hi");
        assertThat(response.time()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void rejectsOverlongEcho() {
        assertThatThrownBy(() -> controller.ping("x".repeat(65))).isInstanceOf(BadRequestException.class);
    }
}
