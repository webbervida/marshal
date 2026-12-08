package app.shortlink.api;

import app.shortlink.domain.LinkService;
import app.shortlink.domain.LinkStore;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class LinkConfig {
    @Bean
    LinkService linkService(LinkStore store, Clock clock) {
        return new LinkService(store, clock);
    }
}
