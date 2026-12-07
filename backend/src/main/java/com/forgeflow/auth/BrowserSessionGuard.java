package com.forgeflow.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

final class BrowserSessionGuard extends OncePerRequestFilter {
    private static final String STAMP = BrowserSessionGuard.class.getName() + ".stamp";
    private final JdbcTemplate jdbc;

    BrowserSessionGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record Stamp(String username, long generation, Instant expires) implements java.io.Serializable {}

    void signedIn(HttpServletRequest request, HttpServletResponse response, String username) {
        Long generation = currentGeneration(username);
        if (generation == null) {
            request.getSession().invalidate();
            SecurityContextHolder.clearContext();
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        request.getSession().setAttribute(STAMP, new Stamp(username, generation, Instant.now().plusSeconds(8 * 60 * 60)));
        response.setStatus(HttpServletResponse.SC_NO_CONTENT);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var session = request.getSession(false);
        if (session != null && session.getAttribute(STAMP) instanceof Stamp stamp) {
            Long generation = currentGeneration(stamp.username());
            if (generation == null || generation != stamp.generation() || !Instant.now().isBefore(stamp.expires())) {
                session.invalidate();
                SecurityContextHolder.clearContext();
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private Long currentGeneration(String username) {
        return jdbc.queryForList("""
            SELECT session_generation FROM employee_accounts WHERE username=? AND enabled=1
            """, Long.class, username).stream().findFirst().orElse(null);
    }
}
