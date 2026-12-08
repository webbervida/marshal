package app.shortlink.common;

import java.time.Clock;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Non-domain example slice. It exists to show the house style: a thin controller,
 * a record response, validation that fails into RFC 9457 Problem Details, and three test styles.
 * It contains no shortener logic.
 */
@RestController
@RequestMapping("/api/v1/ping")
public class PingController {

    private final Clock clock;

    public PingController(Clock clock) {
        this.clock = clock;
    }

    @GetMapping
    public PingResponse ping(@RequestParam(name = "echo", required = false) String echo) {
        if (echo != null && echo.length() > 64) {
            throw new BadRequestException("echo must be at most 64 characters");
        }
        return new PingResponse("ok", echo, Instant.now(clock));
    }

    public record PingResponse(String status, String echo, Instant time) {}
}
