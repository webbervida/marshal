package app.shortlink.security;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.shortlink.api.LinkController;
import app.shortlink.domain.ApiKeyStore;
import app.shortlink.domain.LinkService;
import app.shortlink.domain.OwnerId;
import app.shortlink.domain.Sha256;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(LinkController.class)
@Import(SecurityConfig.class)
class ApiKeyAuthenticationFilterWebTest {

    private static final String KEY = "good-key";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    LinkService linkService;

    @MockitoBean
    ApiKeyStore apiKeyStore;

    @Test
    void validKeyAuthenticatesAsItsOwner() throws Exception {
        OwnerId owner = new OwnerId("alice");
        when(apiKeyStore.findOwnerByKeyHash(Sha256.hex(KEY))).thenReturn(Optional.of(owner));
        when(linkService.list(owner)).thenReturn(List.of());

        mvc.perform(get("/api/v1/links").header("X-Api-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.links").isArray());
        verify(linkService).list(owner);
    }

    @Test
    void lookupUsesOnlyTheHashOfTheKey() throws Exception {
        when(apiKeyStore.findOwnerByKeyHash(anyString())).thenReturn(Optional.empty());

        mvc.perform(get("/api/v1/links").header("X-Api-Key", KEY));

        verify(apiKeyStore).findOwnerByKeyHash(Sha256.hex(KEY));
        verify(apiKeyStore, never()).findOwnerByKeyHash(KEY);
    }

    @Test
    void missingKeyIs401ProblemDetailsOnEveryOwnerRoute() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"https://e.com\"}"),
                get("/api/v1/links"),
                get("/api/v1/links/abc1234"),
                delete("/api/v1/links/abc1234"),
                get("/api/v1/links/abc1234/stats"))) {
            mvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.title").value("Unauthorized"))
                    .andExpect(jsonPath("$.type").value("urn:shortlink:problem:unauthorized"));
        }
        verify(linkService, never()).list(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void unknownKeyIs401() throws Exception {
        when(apiKeyStore.findOwnerByKeyHash(anyString())).thenReturn(Optional.empty());

        mvc.perform(get("/api/v1/links/abc1234").header("X-Api-Key", "wrong"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void keyStoreFailureIs503ProblemDetails() throws Exception {
        when(apiKeyStore.findOwnerByKeyHash(anyString())).thenThrow(new DataAccessResourceFailureException("down"));

        mvc.perform(get("/api/v1/links").header("X-Api-Key", KEY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:unavailable"));
    }

    @Test
    void routesOutsideTheOwnerApiStayDeniedEvenWithAValidKey() throws Exception {
        when(apiKeyStore.findOwnerByKeyHash(Sha256.hex(KEY))).thenReturn(Optional.of(new OwnerId("alice")));

        mvc.perform(get("/api/v1/anything").header("X-Api-Key", KEY)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/anything")).andExpect(status().isForbidden());
        verify(apiKeyStore, never()).findOwnerByKeyHash(anyString());
    }
}
