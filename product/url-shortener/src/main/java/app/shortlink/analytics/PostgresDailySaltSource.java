package app.shortlink.analytics;

import app.shortlink.domain.DailySaltSource;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Daily visitor salt shared through {@code visitor_salt} (ADR 0004). Today's and tomorrow's salts are loaded at
 * startup and by a scheduled refresh ({@code INSERT ... ON CONFLICT DO NOTHING}, then read back, so every instance
 * uses the first writer's salt) and served from memory: the redirect thread never touches the database.
 */
@Component
public class PostgresDailySaltSource implements DailySaltSource, SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(PostgresDailySaltSource.class);
    private static final int SALT_BYTES = 32;

    private static final String INSERT = """
            INSERT INTO visitor_salt (day, salt) VALUES (:day, :salt)
            ON CONFLICT (day) DO NOTHING
            """;
    private static final String SELECT = "SELECT salt FROM visitor_salt WHERE day = :day";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<LocalDate, String> salts = new ConcurrentHashMap<>();
    private final ReentrantLock refreshLock = new ReentrantLock();

    public PostgresDailySaltSource(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public Optional<String> saltFor(LocalDate utcDay) {
        return Optional.ofNullable(salts.get(utcDay));
    }

    @Override
    public void afterSingletonsInstantiated() {
        refresh();
    }

    /** Loads missing salts for today and tomorrow and forgets days before yesterday. Never throws. */
    @Scheduled(fixedDelay = 1, initialDelay = 1, timeUnit = TimeUnit.MINUTES)
    public void refresh() {
        refreshLock.lock();
        try {
            LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
            for (LocalDate day : List.of(today, today.plusDays(1))) {
                if (!salts.containsKey(day)) {
                    salts.put(day, loadOrCreate(day));
                }
            }
            salts.keySet().removeIf(day -> day.isBefore(today.minusDays(1)));
        } catch (DataAccessException e) {
            log.warn("Could not load the daily visitor salt: {}", e.getClass().getSimpleName());
        } finally {
            refreshLock.unlock();
        }
    }

    private String loadOrCreate(LocalDate day) {
        jdbc.sql(INSERT).param("day", day).param("salt", newSalt()).update();
        return jdbc.sql(SELECT).param("day", day).query(String.class).single().strip();
    }

    private String newSalt() {
        byte[] bytes = new byte[SALT_BYTES];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
