package app.shortlink.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns a redirect into a privacy-reduced {@link ClickEvent} and hands it to the {@link ClickSink}. CPU only, no I/O,
 * never throws: a click that cannot be captured is dropped and counted (ADR 0003). The raw IP never leaves this call.
 */
public final class ClickCapture {

    private final Clock clock;
    private final DailySaltSource salts;
    private final ClickSink sink;

    public ClickCapture(Clock clock, DailySaltSource salts, ClickSink sink) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.salts = Objects.requireNonNull(salts, "salts");
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    /**
     * @param code the resolved short code
     * @param clientIp the client address; hashed, never stored
     * @param referer the Referer header or null; only its host is kept
     * @param userAgent the User-Agent header or null; only its class is kept
     */
    public void capture(String code, String clientIp, String referer, String userAgent) {
        try {
            Instant now = clock.instant();
            Optional<String> salt = salts.saltFor(LocalDate.ofInstant(now, ZoneOffset.UTC));
            if (salt.isEmpty()) {
                countDropped();
                return;
            }
            ClickEvent event = new ClickEvent(
                    code,
                    now,
                    ReferrerHost.of(referer),
                    UserAgentClassifier.classify(userAgent),
                    VisitorHasher.hash(clientIp == null ? "" : clientIp, salt.get()));
            sink.offer(event);
        } catch (RuntimeException e) {
            countDropped();
        }
    }

    private void countDropped() {
        try {
            sink.dropped(1);
        } catch (RuntimeException ignored) {
            // capturing must never fail the redirect
        }
    }
}
