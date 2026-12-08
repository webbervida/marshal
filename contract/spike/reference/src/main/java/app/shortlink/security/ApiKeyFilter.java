package app.shortlink.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class ApiKeyFilter extends OncePerRequestFilter {
    private final Map<String, String> ownerByKeyHash = new HashMap<>();

    public ApiKeyFilter(String bootstrapKeys) {
        if (bootstrapKeys != null) {
            for (String pair : bootstrapKeys.split(",")) {
                String[] p = pair.strip().split(":", 2);
                if (p.length == 2 && !p[0].isBlank() && !p[1].isBlank()) {
                    ownerByKeyHash.put(hash(p[1]), p[0]);
                }
            }
        }
    }

    static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String key = req.getHeader("X-Api-Key");
        if (key != null) {
            String owner = ownerByKeyHash.get(hash(key));
            if (owner != null) {
                SecurityContextHolder.getContext()
                        .setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
            }
        }
        chain.doFilter(req, res);
    }
}
