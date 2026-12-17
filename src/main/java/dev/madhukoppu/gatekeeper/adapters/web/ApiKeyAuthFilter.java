package dev.madhukoppu.gatekeeper.adapters.web;

import dev.madhukoppu.gatekeeper.domain.Hashing;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates MCP clients by API key. Keys are configured as SHA-256 hashes, so the config never holds the
 * key itself. Every configured hash is compared in constant time. Deliberately not a bean, so Spring Boot does
 * not also register it as a global servlet filter.
 */
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-API-Key";

    private final Map<String, String> keyHashesByName;

    public ApiKeyAuthFilter(Map<String, String> keyHashesByName) {
        this.keyHashesByName = Map.copyOf(keyHashesByName);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String key = request.getHeader(HEADER);
        if (key != null && !key.isBlank()) {
            String presented = Hashing.sha256Hex(key);
            String matched = null;
            for (var e : keyHashesByName.entrySet()) {
                if (Hashing.constantTimeEquals(presented, e.getValue().toLowerCase()) && matched == null) {
                    matched = e.getKey();
                }
            }
            if (matched != null) {
                var auth = UsernamePasswordAuthenticationToken.authenticated(matched, null,
                        List.of(new SimpleGrantedAuthority("ROLE_AGENT")));
                SecurityContextHolder.getContext().setAuthentication(auth);
            }
        }
        chain.doFilter(request, response);
    }
}
