package app.shortlink.domain;

import java.time.LocalDate;
import java.util.Optional;

/** Port: the visitor-hash salt (hex) shared by all instances for a UTC day. Served from memory, never blocking. */
public interface DailySaltSource {

    /** The salt of the given UTC day, or empty if it is not loaded (the click is then dropped). */
    Optional<String> saltFor(LocalDate utcDay);
}
