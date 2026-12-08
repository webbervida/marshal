package app.shortlink.review;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.shortlink.analytics.JdbcCampaignStatsQuery;
import app.shortlink.api.CampaignController;
import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.CampaignPolicy;
import app.shortlink.domain.CampaignAnalyticsService;
import app.shortlink.domain.OwnerId;
import app.shortlink.domain.Sha256;
import app.shortlink.security.SecurityConfig;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Cross-check, ported from chain c1 B3 review finding F1 (class names only). Review repro: the key lookup succeeds, then no database connection can be obtained for the campaign stats
 * transaction (database lost, or pool exhausted). The route must answer 503 unavailable, as api/openapi.yaml and
 * DESIGN "Failure behaviour" state.
 */
@WebMvcTest(CampaignController.class)
@Import(SecurityConfig.class)
class CampaignStatsDbOutageCrossCheckTest {

    private static final String KEY = "review-key";

    @TestConfiguration
    static class UnreachableDatabase {
        @Bean
        CampaignAnalyticsService campaignAnalyticsService() {
            // Nothing listens on port 1: every connection attempt is refused.
            DriverManagerDataSource dataSource = new DriverManagerDataSource(
                    "jdbc:postgresql://127.0.0.1:1/shortlink?connectTimeout=1", "shortlink", "shortlink");
            return new CampaignAnalyticsService(
                    new CampaignPolicy(true),
                    new JdbcCampaignStatsQuery(JdbcClient.create(dataSource), new JdbcTransactionManager(dataSource)));
        }
    }

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ApiKeyStore apiKeyStore;

    @Test
    void campaignStatsAnswer503WhenNoConnectionCanBeOpened() throws Exception {
        when(apiKeyStore.findOwnerByKeyHash(Sha256.hex(KEY))).thenReturn(Optional.of(new OwnerId("alice")));

        mvc.perform(get("/api/v1/campaigns/Spring/stats").header("X-Api-Key", KEY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:unavailable"));
    }
}
