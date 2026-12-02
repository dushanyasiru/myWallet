package com.yasiru.wallet.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** If APP_ACCESS_KEY is set, /api/** (except /api/ping) requires header X-Access-Key. */
@Component
public class AccessKeyFilter extends OncePerRequestFilter {
    private final String key;

    public AccessKeyFilter(@Value("${app.access-key:}") String key) {
        this.key = key == null ? "" : key.trim();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String p = request.getRequestURI();
        return key.isEmpty() || !p.startsWith("/api/") || p.equals("/api/ping");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String given = req.getHeader("X-Access-Key");
        boolean ok = given != null && MessageDigest.isEqual(
                given.getBytes(StandardCharsets.UTF_8), key.getBytes(StandardCharsets.UTF_8));
        if (ok) {
            chain.doFilter(req, res);
        } else {
            res.setStatus(401);
            res.setContentType("application/json");
            res.getWriter().write("{\"error\":\"Access key required\"}");
        }
    }
}
