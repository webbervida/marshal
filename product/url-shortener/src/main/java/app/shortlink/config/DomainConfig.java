package app.shortlink.config;

import app.shortlink.domain.AliasPolicy;
import app.shortlink.domain.CampaignPolicy;
import app.shortlink.domain.CampaignStatsQuery;
import app.shortlink.domain.CampaignStatsService;
import app.shortlink.domain.ClickStatsQuery;
import app.shortlink.domain.CodeGenerator;
import app.shortlink.domain.LinkService;
import app.shortlink.domain.LinkStore;
import app.shortlink.domain.RedirectLookup;
import app.shortlink.domain.UrlPolicy;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the plain-Java domain services as beans; the domain itself stays Spring-free. */
@Configuration
@EnableConfigurationProperties({ShortlinkProperties.class, FeatureProperties.class})
public class DomainConfig {

    @Bean
    CampaignPolicy campaignPolicy(FeatureProperties features) {
        return new CampaignPolicy(features.campaigns());
    }

    @Bean
    CampaignStatsService campaignStatsService(CampaignPolicy campaignPolicy, CampaignStatsQuery campaignStatsQuery) {
        return new CampaignStatsService(campaignPolicy, campaignStatsQuery);
    }

    @Bean
    UrlPolicy urlPolicy(ShortlinkProperties properties) {
        return new UrlPolicy(properties.publicHost(), properties.blockedHosts());
    }

    @Bean
    AliasPolicy aliasPolicy() {
        return new AliasPolicy();
    }

    @Bean
    CodeGenerator codeGenerator() {
        return new CodeGenerator();
    }

    @Bean
    LinkService linkService(
            LinkStore linkStore,
            UrlPolicy urlPolicy,
            AliasPolicy aliasPolicy,
            CodeGenerator codeGenerator,
            RedirectLookup redirectLookup,
            Clock clock,
            ClickStatsQuery clickStatsQuery,
            CampaignPolicy campaignPolicy) {
        return new LinkService(
                linkStore,
                urlPolicy,
                aliasPolicy,
                codeGenerator,
                redirectLookup,
                clock,
                clickStatsQuery,
                campaignPolicy);
    }
}
