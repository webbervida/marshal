package app.shortlink.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/** Routes that stay denied (and any access-denied decision): 403 Problem Details instead of a bare error page. */
public final class ProblemAccessDeniedHandler implements AccessDeniedHandler, AuthenticationEntryPoint {

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException {
        write(response);
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        write(response);
    }

    private static void write(HttpServletResponse response) throws IOException {
        ProblemResponses.write(
                response, HttpServletResponse.SC_FORBIDDEN, "forbidden", "Forbidden", "Access to this route is denied");
    }
}
