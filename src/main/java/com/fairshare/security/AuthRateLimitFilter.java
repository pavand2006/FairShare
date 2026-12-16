package com.fairshare.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class AuthRateLimitFilter extends OncePerRequestFilter {

    public static final int MAX_TRACKED_KEYS = 10_000;
    private static final int MAX_IP_KEY_LENGTH = 128;

    private final int maxRequests;
    private final long windowNanos;
    private final Map<String, WindowCounter> counters = new HashMap<>();

    public AuthRateLimitFilter(
            @Value("${fairshare.rate-limit.auth.max-requests:20}") int maxRequests,
            @Value("${fairshare.rate-limit.auth.window-seconds:60}") long windowSeconds) {
        if (maxRequests <= 0 || windowSeconds <= 0) {
            throw new IllegalStateException("Auth rate-limit settings must be positive.");
        }
        this.maxRequests = maxRequests;
        this.windowNanos = Duration.ofSeconds(windowSeconds).toNanos();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        return !"/login".equals(path) && !"/register".equals(path) && !"/oauth2/google".equals(path);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String key = resolveClientIp(request) + ":" + request.getRequestURI();
        if (!recordAndCheck(key, System.nanoTime())) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write("Too many authentication attempts. Please wait a minute and try again.");
            return;
        }

        filterChain.doFilter(request, response);
    }

    public void reset() {
        synchronized (counters) {
            counters.clear();
        }
    }

    private boolean recordAndCheck(String key, long now) {
        synchronized (counters) {
            WindowCounter existing = counters.get(key);
            if (existing != null) {
                if (now - existing.windowStartNanos >= windowNanos) {
                    existing.windowStartNanos = now;
                    existing.count = 1;
                    return true;
                }
                existing.count++;
                return existing.count <= maxRequests;
            }

            if (counters.size() >= MAX_TRACKED_KEYS) {
                counters.entrySet().removeIf(entry -> now - entry.getValue().windowStartNanos >= windowNanos);
                if (counters.size() >= MAX_TRACKED_KEYS) {
                    String victimKey = findOldestUnblockedKey(now);
                    if (victimKey == null) {
                        // All tracked slots are actively rate-limited: fail closed instead of clearing limits.
                        return false;
                    }
                    counters.remove(victimKey);
                }
            }

            counters.put(key, new WindowCounter(now, 1));
            return true;
        }
    }

    private String findOldestUnblockedKey(long now) {
        String victimKey = null;
        long oldestElapsed = -1L;
        for (Map.Entry<String, WindowCounter> entry : counters.entrySet()) {
            WindowCounter counter = entry.getValue();
            if (counter.count < maxRequests) {
                long elapsed = now - counter.windowStartNanos;
                if (victimKey == null || elapsed > oldestElapsed) {
                    victimKey = entry.getKey();
                    oldestElapsed = elapsed;
                }
            }
        }
        return victimKey;
    }

    private String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return "unknown";
        }
        String trimmed = remoteAddr.trim();
        return trimmed.length() > MAX_IP_KEY_LENGTH ? "invalid-ip" : trimmed;
    }

    private static final class WindowCounter {
        long windowStartNanos;
        int count;

        WindowCounter(long windowStartNanos, int count) {
            this.windowStartNanos = windowStartNanos;
            this.count = count;
        }
    }
}
