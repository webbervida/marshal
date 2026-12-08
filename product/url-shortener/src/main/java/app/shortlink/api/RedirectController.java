package app.shortlink.api;

import app.shortlink.common.ProblemErrorController;
import app.shortlink.domain.ClickCapture;
import app.shortlink.domain.LinkService;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public redirect: GET /{code} -> 302 to the stored normalized target url. No authentication. After resolving, the
 * click is captured asynchronously; capture never fails or slows the redirect. Nothing request-specific is logged.
 */
@RestController
public class RedirectController {

    /** Set explicitly so Spring Security's cache-control header writer leaves it alone. */
    static final String CACHE_CONTROL = "private, no-store";

    private final LinkService linkService;
    private final ClickCapture clickCapture;

    public RedirectController(LinkService linkService, ClickCapture clickCapture) {
        this.linkService = linkService;
        this.clickCapture = clickCapture;
    }

    @GetMapping("/{code}")
    public ResponseEntity<?> redirect(@PathVariable String code, HttpServletRequest request) {
        if (request.getDispatcherType() == DispatcherType.ERROR) {
            // Defence in depth: an error dispatch must never resolve (or count a click for) a user's link.
            return ProblemErrorController.render(request);
        }
        String target = linkService.resolve(code);
        capture(code, request);
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, target)
                .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
                .build();
    }

    private void capture(String code, HttpServletRequest request) {
        try {
            clickCapture.capture(
                    code,
                    request.getRemoteAddr(),
                    request.getHeader(HttpHeaders.REFERER),
                    request.getHeader(HttpHeaders.USER_AGENT));
        } catch (RuntimeException ignored) {
            // Click capture is lossy by design (ADR 0003); the redirect must not fail. No request data is logged.
        }
    }
}
