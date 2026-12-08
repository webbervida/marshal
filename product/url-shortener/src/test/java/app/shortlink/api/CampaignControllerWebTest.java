package app.shortlink.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.CampaignStats;
import app.shortlink.domain.CampaignStatsService;
import app.shortlink.domain.FeatureDisabledException;
import app.shortlink.domain.InvalidInputException;
import app.shortlink.domain.OwnerId;
import app.shortlink.domain.Sha256;
import app.shortlink.security.SecurityConfig;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(CampaignController.class)
@Import(SecurityConfig.class)
class CampaignControllerWebTest {

    private static final String KEY = "test-key";
    private static final OwnerId OWNER = new OwnerId("alice");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CampaignStatsService campaignStatsService;

    @MockitoBean
    ApiKeyStore apiKeyStore;

    @BeforeEach
    void authenticate() {
        when(apiKeyStore.findOwnerByKeyHash(Sha256.hex(KEY))).thenReturn(Optional.of(OWNER));
    }

    @Test
    void statsAnswers200WithTheCampaignShape() throws Exception {
        when(campaignStatsService.stats(OWNER, "Spring"))
                .thenReturn(new CampaignStats(
                        "Spring",
                        5,
                        List.of(
                                new CampaignStats.DayClicks(LocalDate.of(2026, 12, 1), 4),
                                new CampaignStats.DayClicks(LocalDate.of(2026, 12, 2), 1)),
                        List.of(new CampaignStats.LinkClicks("aaa", 3), new CampaignStats.LinkClicks("bbb", 2))));

        mvc.perform(get("/api/v1/campaigns/Spring/stats").header("X-Api-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                                {"campaign":"Spring","totalClicks":5,
                                 "clicksByDay":[{"date":"2026-12-01","clicks":4},{"date":"2026-12-02","clicks":1}],
                                 "links":[{"code":"aaa","totalClicks":3},{"code":"bbb","totalClicks":2}]}
                                """, true));
    }

    @Test
    void emptyStatsAnswer200WithZerosAndEmptyLists() throws Exception {
        when(campaignStatsService.stats(OWNER, "unused")).thenReturn(CampaignStats.empty("unused"));

        mvc.perform(get("/api/v1/campaigns/unused/stats").header("X-Api-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(content()
                        .json("{\"campaign\":\"unused\",\"totalClicks\":0,\"clicksByDay\":[],\"links\":[]}", true));
    }

    @Test
    void withoutKeyIs401BeforeTheService() throws Exception {
        mvc.perform(get("/api/v1/campaigns/Spring/stats"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        verify(campaignStatsService, never()).stats(any(), anyString());
    }

    @Test
    void unknownKeyIs401BeforeTheService() throws Exception {
        mvc.perform(get("/api/v1/campaigns/Spring/stats").header("X-Api-Key", "nope"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        verify(campaignStatsService, never()).stats(any(), anyString());
    }

    @Test
    void featureDisabledIs404NotFoundProblem() throws Exception {
        when(campaignStatsService.stats(OWNER, "Spring")).thenThrow(new FeatureDisabledException());

        mvc.perform(get("/api/v1/campaigns/Spring/stats").header("X-Api-Key", KEY))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:not-found"))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void invalidCampaignIs400InvalidRequestProblem() throws Exception {
        when(campaignStatsService.stats(OWNER, "a.b")).thenThrow(new InvalidInputException("campaign is invalid"));

        mvc.perform(get("/api/v1/campaigns/a.b/stats").header("X-Api-Key", KEY))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:invalid-request"));
    }

    @Test
    void databaseFailureIs503() throws Exception {
        when(campaignStatsService.stats(OWNER, "Spring")).thenThrow(new DataAccessResourceFailureException("down"));

        mvc.perform(get("/api/v1/campaigns/Spring/stats").header("X-Api-Key", KEY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:unavailable"));
    }
}
