package app.shortlink.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.shortlink.domain.ClickCapture;
import app.shortlink.domain.LinkGoneException;
import app.shortlink.domain.LinkNotFoundException;
import app.shortlink.domain.LinkService;
import app.shortlink.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(RedirectController.class)
@Import(SecurityConfig.class)
class RedirectControllerWebTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    LinkService linkService;

    @MockitoBean
    ClickCapture clickCapture;

    @Test
    void redirectCapturesTheClickWithRemoteAddrRefererAndUserAgent() throws Exception {
        when(linkService.resolve("abc1234")).thenReturn("https://example.com/x");

        mvc.perform(get("/abc1234")
                        .header("Referer", "https://news.example.com/a?b=c")
                        .header("User-Agent", "Zzyzx/1.0")
                        .with(r -> {
                            r.setRemoteAddr("192.0.2.7");
                            return r;
                        }))
                .andExpect(status().isFound());

        verify(clickCapture).capture("abc1234", "192.0.2.7", "https://news.example.com/a?b=c", "Zzyzx/1.0");
    }

    @Test
    void captureFailureNeverFailsTheRedirect() throws Exception {
        when(linkService.resolve("abc1234")).thenReturn("https://example.com/x");
        doThrow(new IllegalStateException("boom")).when(clickCapture).capture(any(), any(), any(), any());

        mvc.perform(get("/abc1234"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/x"));
    }

    @Test
    void unresolvedCodeCapturesNothing() throws Exception {
        when(linkService.resolve("nope")).thenThrow(new LinkNotFoundException());

        mvc.perform(get("/nope")).andExpect(status().isNotFound());

        verifyNoInteractions(clickCapture);
    }

    @Test
    void redirectIsPublic302WithLocationAndOurCacheControlUntouchedBySecurity() throws Exception {
        when(linkService.resolve("abc1234")).thenReturn("https://xn--bcher-kva.example/x");

        mvc.perform(get("/abc1234"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://xn--bcher-kva.example/x"))
                .andExpect(header().stringValues("Cache-Control", "private, no-store"))
                .andExpect(header().doesNotExist("Pragma"))
                .andExpect(header().doesNotExist("Expires"))
                .andExpect(content().string(""));
    }

    @Test
    void unknownCodeIs404ProblemDetails() throws Exception {
        when(linkService.resolve("nope")).thenThrow(new LinkNotFoundException());

        mvc.perform(get("/nope"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:not-found"))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void expiredLinkIs410LinkExpired() throws Exception {
        when(linkService.resolve("old1234")).thenThrow(new LinkGoneException(LinkGoneException.Reason.EXPIRED));

        mvc.perform(get("/old1234"))
                .andExpect(status().isGone())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:link-expired"))
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.title").value("Link expired"));
    }

    @Test
    void disabledLinkIs410LinkDisabled() throws Exception {
        when(linkService.resolve("off1234")).thenThrow(new LinkGoneException(LinkGoneException.Reason.DISABLED));

        mvc.perform(get("/off1234"))
                .andExpect(status().isGone())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:link-disabled"))
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.title").value("Link disabled"));
    }

    @Test
    void databaseDownOnACacheMissIs503() throws Exception {
        when(linkService.resolve("abc1234")).thenThrow(new DataAccessResourceFailureException("db down"));

        mvc.perform(get("/abc1234"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:shortlink:problem:unavailable"));
    }

    @Test
    void onlySingleSegmentGetIsPublic() throws Exception {
        mvc.perform(get("/abc1234/more")).andExpect(status().isForbidden());
        mvc.perform(post("/abc1234")).andExpect(status().isForbidden());
        verifyNoInteractions(linkService);
    }
}
