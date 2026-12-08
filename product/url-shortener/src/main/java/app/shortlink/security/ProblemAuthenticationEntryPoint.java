package app.shortlink.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

/** Missing or unknown X-Api-Key on a protected route: 401 Problem Details (REQ-027). */
public final class ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint {

    @Override
    public void commence(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException authException)
            throws IOException {
        ProblemResponses.write(
                response,
                HttpServletResponse.SC_UNAUTHORIZED,
                "unauthorized",
                "Unauthorized",
                "A valid X-Api-Key header is required");
    }
}
