package dev.madhukoppu.gatekeeper.adapters.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * On the approver door, any request that carries machine credentials is refused outright (403), even before
 * login is considered. An agent should never get as far as a login form here.
 */
public class AgentCredentialRejectFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getHeader(ApiKeyAuthFilter.HEADER) != null || request.getHeader("Authorization") != null) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "agent credentials are not accepted on the approval endpoint");
            return;
        }
        chain.doFilter(request, response);
    }
}
