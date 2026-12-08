package app.shortlink.common;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Replaces Boot's whitelabel/JSON error page: errors raised outside Spring MVC's exception handlers (container
 * {@code sendError}, firewall rejections) are rendered as Problem Details too. Carries no request data.
 */
@RestController
public class ProblemErrorController implements ErrorController {

    /** The property Boot 4 uses for the container error dispatch (ErrorPage registration). */
    public static final String ERROR_PATH = "${spring.web.error.path:/_internal/error}";

    @RequestMapping(ERROR_PATH)
    ResponseEntity<ProblemDetail> error(HttpServletRequest request) {
        return render(request);
    }

    /** The Problem Details response for a container error dispatch (status from the dispatch, default 500). */
    public static ResponseEntity<ProblemDetail> render(HttpServletRequest request) {
        int status = statusOf(request);
        ProblemDetail pd = ProblemDetail.forStatus(status);
        ProblemTypes.complete(pd, status);
        return ResponseEntity.status(status).body(pd);
    }

    private static int statusOf(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        if (code instanceof Integer i && i >= 400 && i <= 599) {
            return i;
        }
        return HttpStatus.INTERNAL_SERVER_ERROR.value();
    }
}
