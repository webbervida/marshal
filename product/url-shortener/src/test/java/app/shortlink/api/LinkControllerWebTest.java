package app.shortlink.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.shortlink.domain.AliasTakenException;
import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.CreateLinkCommand;
import app.shortlink.domain.CreateLinkResult;
import app.shortlink.domain.IdempotencyConflictException;
import app.shortlink.domain.InvalidInputException;
import app.shortlink.domain.Link;
import app.shortlink.domain.LinkNotFoundException;
import app.shortlink.domain.LinkService;
import app.shortlink.domain.NotOwnerException;
import app.shortlink.domain.OwnerId;
import app.shortlink.domain.Sha256;
import app.shortlink.security.SecurityConfig;
import java.time.Instant;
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
@Import(SecurityConfig.class)
class LinkControllerWebTest {

    private static final String KEY = "test-key";
    private static final OwnerId OWNER = new OwnerId("alice");
    private static final Instant CREATED = Instant.parse("2026-06-01T12:00:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    LinkService linkService;

    @MockitoBean
    ApiKeyStore apiKeyStore;

    @BeforeEach
    void authenticate() {
        when(apiKeyStore.findOwnerByKeyHash(Sha256.hex(KEY))).thenReturn(Optional.of(OWNER));
    }

    @Test
    void createAnswers201WithLocationAndNullExpiresAt() throws Exception {
        Link link = new Link("aZ3k9Qx", OWNER, "https://example.com/a", null, false, CREATED);
        when(linkService.create(OWNER, new CreateLinkCommand("https://example.com/a", null, null), null))
                .thenReturn(new CreateLinkResult(link, true));

        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/a\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/links/aZ3k9Qx"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(
                        content().json("{\"code\":\"aZ3k9Qx\",\"url\":\"https://example.com/a\",\"expiresAt\":null}"));
    }

    @Test
    void createPassesAliasAndExpiresAtAndEchoesExpiresAt() throws Exception {
        Instant expiresAt = Instant.parse("2027-12-31T23:59:59Z");
        Link link = new Link("MyLink1", OWNER, "https://example.com/a", expiresAt, false, CREATED);
        when(linkService.create(
                        OWNER, new CreateLinkCommand("https://example.com/a", "MyLink1", "2027-12-31T23:59:59Z"), null))
                .thenReturn(new CreateLinkResult(link, true));

        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/a\",\"alias\":\"MyLink1\","
                                + "\"expiresAt\":\"2027-12-31T23:59:59Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("MyLink1"))
                .andExpect(jsonPath("$.expiresAt").value("2027-12-31T23:59:59Z"));
    }

    @Test
    void invalidInputIs400ProblemDetails() throws Exception {
        when(linkService.create(eq(OWNER), any(), any())).thenThrow(new InvalidInputException("url is required"));

        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:invalid-request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Invalid request"));
    }

    @Test
    void malformedJsonIs400ProblemDetails() throws Exception {
        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void aliasTakenIs409() throws Exception {
        when(linkService.create(eq(OWNER), any(), any())).thenThrow(new AliasTakenException());

        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\",\"alias\":\"taken\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:alias-taken"));
    }

    @Test
    void idempotentReplayAnswers200WithoutLocation() throws Exception {
        Link link = new Link("aZ3k9Qx", OWNER, "https://example.com/a", null, false, CREATED);
        when(linkService.create(OWNER, new CreateLinkCommand("https://example.com/a", null, null), "idem-1"))
                .thenReturn(new CreateLinkResult(link, false));

        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/a\"}"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(jsonPath("$.code").value("aZ3k9Qx"));
    }

    @Test
    void idempotencyConflictIs409() throws Exception {
        when(linkService.create(eq(OWNER), any(), eq("idem-2"))).thenThrow(new IdempotencyConflictException());

        mvc.perform(post("/api/v1/links")
                        .header("X-Api-Key", KEY)
                        .header("Idempotency-Key", "idem-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/b\"}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:idempotency-conflict"));
    }

    @Test
    void listReturnsLinksWithAllFields() throws Exception {
        when(linkService.list(OWNER))
                .thenReturn(List.of(
                        new Link("aaaaaaa", OWNER, "https://example.com/1", null, false, CREATED),
                        new Link(
                                "bbbbbbb",
                                OWNER,
                                "https://example.com/2",
                                Instant.parse("2027-01-01T00:00:00Z"),
                                true,
                                CREATED)));

        mvc.perform(get("/api/v1/links").header("X-Api-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                                {"links":[
                                  {"code":"aaaaaaa","url":"https://example.com/1","expiresAt":null,"disabled":false},
                                  {"code":"bbbbbbb","url":"https://example.com/2","expiresAt":"2027-01-01T00:00:00Z","disabled":true}
                                ]}
                                """));
    }

    @Test
    void getReturnsDetails() throws Exception {
        when(linkService.get(OWNER, "aaaaaaa"))
                .thenReturn(new Link("aaaaaaa", OWNER, "https://example.com/1", null, false, CREATED));

        mvc.perform(get("/api/v1/links/aaaaaaa").header("X-Api-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(content()
                        .json("{\"code\":\"aaaaaaa\",\"url\":\"https://example.com/1\",\"expiresAt\":null,"
                                + "\"disabled\":false}"));
    }

    @Test
    void getOtherOwnersLinkIs403() throws Exception {
        when(linkService.get(OWNER, "theirs1")).thenThrow(new NotOwnerException());

        mvc.perform(get("/api/v1/links/theirs1").header("X-Api-Key", KEY))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void getUnknownIs404() throws Exception {
        when(linkService.get(OWNER, "unknown")).thenThrow(new LinkNotFoundException());

        mvc.perform(get("/api/v1/links/unknown").header("X-Api-Key", KEY))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:not-found"));
    }

    @Test
    void deleteAnswers204WithEmptyBody() throws Exception {
        mvc.perform(delete("/api/v1/links/aaaaaaa").header("X-Api-Key", KEY))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(linkService).disable(OWNER, "aaaaaaa");
    }

    @Test
    void deleteOtherOwnersLinkIs403() throws Exception {
        doThrow(new NotOwnerException()).when(linkService).disable(OWNER, "theirs1");

        mvc.perform(delete("/api/v1/links/theirs1").header("X-Api-Key", KEY)).andExpect(status().isForbidden());
    }

    @Test
    void databaseFailureIs503ProblemDetails() throws Exception {
        when(linkService.list(OWNER)).thenThrow(new DataAccessResourceFailureException("db down"));

        mvc.perform(get("/api/v1/links").header("X-Api-Key", KEY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:unavailable"))
                .andExpect(jsonPath("$.detail").value("The service is temporarily unavailable"));
    }
}
