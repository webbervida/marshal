package app.shortlink.config;

import app.shortlink.analytics.ClickBatchWriter;
import app.shortlink.analytics.ClickQueue;
import app.shortlink.analytics.ClickRepository;
import app.shortlink.domain.ClickCapture;
import app.shortlink.domain.DailySaltSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Click capture and stats wiring (shortlink.clicks.*); scheduling drives the daily salt refresh. */
@Configuration
@EnableScheduling
public class AnalyticsConfig {

    private static final int DEFAULT_QUEUE_CAPACITY = 10_000;
    private static final int DEFAULT_BATCH_SIZE = 500;
    private static final Duration DEFAULT_FLUSH_INTERVAL = Duration.ofSeconds(1);
    /** Clicks must show up in stats within 5 s (REQ-035). */
    private static final Duration MAX_FLUSH_INTERVAL = Duration.ofSeconds(1);

    @Bean
    ClickQueue clickQueue(ShortlinkProperties properties, MeterRegistry meterRegistry) {
        ShortlinkProperties.Clicks clicks = properties.clicks();
        int capacity = clicks == null || clicks.queueCapacity() <= 0 ? DEFAULT_QUEUE_CAPACITY : clicks.queueCapacity();
        return new ClickQueue(capacity, meterRegistry);
    }

    @Bean
    ClickBatchWriter clickBatchWriter(
            ClickQueue clickQueue, ClickRepository clickRepository, ShortlinkProperties properties) {
        ShortlinkProperties.Clicks clicks = properties.clicks();
        int batchSize = clicks == null || clicks.batchSize() <= 0 ? DEFAULT_BATCH_SIZE : clicks.batchSize();
        Duration flush = clicks == null
                        || clicks.flushInterval() == null
                        || clicks.flushInterval().isZero()
                        || clicks.flushInterval().isNegative()
                ? DEFAULT_FLUSH_INTERVAL
                : clicks.flushInterval();
        if (flush.compareTo(MAX_FLUSH_INTERVAL) > 0) {
            flush = MAX_FLUSH_INTERVAL;
        }
        return new ClickBatchWriter(clickQueue, clickRepository, batchSize, flush);
    }

    @Bean
    ClickCapture clickCapture(Clock clock, DailySaltSource dailySaltSource, ClickQueue clickQueue) {
        return new ClickCapture(clock, dailySaltSource, clickQueue);
    }
}
