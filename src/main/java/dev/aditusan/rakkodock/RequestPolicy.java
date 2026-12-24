package dev.aditusan.rakkodock;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
final class RequestPolicy extends OncePerRequestFilter {
    private final Settings settings;
    private final Map<String, Deque<Long>> upgrades = new HashMap<>();

    RequestPolicy(Settings settings) { this.settings = settings; }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("Cache-Control", "no-store");
        String origin = req.getHeader("Origin");
        boolean secure = req.isSecure() || "https".equalsIgnoreCase(req.getHeader("X-Forwarded-Proto"));
        String expected = settings.publicOrigin.isEmpty()
                ? (secure ? "https://" : "http://") + req.getHeader("Host") : settings.publicOrigin;
        if (!Settings.validOrigin(expected) ||
                (origin != null && !origin.equals(expected) && !Settings.loopback(origin))) {
            res.setStatus(403);
            res.setContentType("application/json");
            res.getWriter().write("{\"error\":\"Origin is not allowed\"}");
            return;
        }
        if (origin != null) {
            res.setHeader("Access-Control-Allow-Origin", origin);
            res.setHeader("Vary", "Origin");
        }
        if ("OPTIONS".equals(req.getMethod())) {
            res.setHeader("Access-Control-Allow-Methods", "GET,POST,OPTIONS");
            res.setHeader("Access-Control-Allow-Headers", "Authorization,Content-Type");
            res.setHeader("Access-Control-Max-Age", "600");
            res.setStatus(204);
            return;
        }
        if ("websocket".equalsIgnoreCase(req.getHeader("Upgrade"))) {
            if (!"/signal".equals(req.getRequestURI()) || req.getQueryString() != null) {
                res.setStatus(403);
                return;
            }
            String ip = req.getRemoteAddr();
            String forwarded = req.getHeader("X-Forwarded-For");
            if (forwarded != null && System.getenv("DYNO") != null) {
                ip = forwarded.substring(forwarded.lastIndexOf(',') + 1).trim();
            }
            if (!allowUpgrade(ip, System.currentTimeMillis())) {
                res.setStatus(429);
                return;
            }
        }
        String websocket = expected.replaceFirst("^http", "ws");
        res.setHeader("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; "
                + "connect-src 'self' " + websocket + "; worker-src 'self'; frame-ancestors 'none'; "
                + "base-uri 'none'; form-action 'self'");
        chain.doFilter(req, res);
    }

    synchronized boolean allowUpgrade(String ip, long now) {
        if (upgrades.size() >= 10000 && !upgrades.containsKey(ip)) return false;
        Deque<Long> attempts = upgrades.computeIfAbsent(ip, ignored -> new ArrayDeque<>());
        while (!attempts.isEmpty() && attempts.peekFirst() <= now - 60000) attempts.removeFirst();
        if (attempts.size() >= 40) return false;
        attempts.addLast(now);
        return true;
    }

    @Scheduled(fixedDelay = 20000)
    synchronized void prune() {
        long cutoff = System.currentTimeMillis() - 60000;
        upgrades.values().removeIf(events -> events.getLast() <= cutoff);
    }
}
