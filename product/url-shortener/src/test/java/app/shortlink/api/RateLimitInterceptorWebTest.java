package app.shortlink.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.shortlink.config.WebConfig;
import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.CreationRateLimiter;
import app.shortlink.domain.LinkService;
import app.shortlink.domain.OwnerId;
import app.shortlink.domain.RateLimitedException;
import app.shortlink.domain.Sha256;
import app.shortlink.security.SecurityConfig;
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

@WebMvcTest(LinkController.class)
@Import({SecurityConfig.class, WebConfig.class})
class RateLimitInterceptorWebTest {

    private static final String KEY = "test-key";
    private static final OwnerId OWNER = new OwnerId("alice");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    LinkService linkService;

    @MockitoBean
    ApiKeyStore apiKeyStore;

    @MockitoBean
    CreationRateLimiter limiter;

    @BeforeEach
    void authenticate() {
        when(apiKeyStore.findOwnerByKeyHash(Sha256.hex(KEY))).thenReturn(Optional.of(OWNER));
    }

    @Test
    void refusedCreationIs429ProblemWithRetryAfterAndNeverReachesTheService() throws Exception {
        doThrow(new RateLimitedException(17)).when(limiter).consume(OWNER);

        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/a\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "17"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:rate-limited"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.title").value("Too many requests"));

        verifyNoInteractions(linkService);
    }

    @Test
    void malformedBodyStillCounts() throws Exception {
        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:invalid-request"))
                .andExpect(jsonPath("$.status").value(400));

        verify(limiter, times(1)).consume(OWNER);
    }

    @Test
    void unauthenticatedRequestsDoNotCount() throws Exception {
        mvc.perform(post("/api/v1/links")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/a\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", "wrong")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/a\"}"))
                .andExpect(status().isUnauthorized());

        verify(limiter, never()).consume(any());
    }

    @Test
    void listingDoesNotCount() throws Exception {
        when(linkService.list(OWNER)).thenReturn(List.of());

        mvc.perform(get("/api/v1/links").header("X-Api-Key", KEY)).andExpect(status().isOk());

        verify(limiter, never()).consume(any());
    }

    @Test
    void limiterStoreFailureIs503() throws Exception {
        doThrow(new DataAccessResourceFailureException("db down")).when(limiter).consume(OWNER);

        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/a\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:unavailable"));

        verifyNoInteractions(linkService);
    }
}
