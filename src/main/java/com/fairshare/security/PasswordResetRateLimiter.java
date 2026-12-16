package com.fairshare.security;

import com.fairshare.config.PasswordResetProperties;
import com.fairshare.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class PasswordResetRateLimiter {

    public static final int MAX_TRACKED_KEYS = 10_000;
    private static final int MAX_EMAIL_KEY_LENGTH = 255;
    private static final int MAX_IP_KEY_LENGTH = 128;
    private static final String OVERSIZE_EMAIL_KEY = "__oversize__";

    private final int ipMaxRequests;
    private final int accountMaxRequests;
    private final int resetSubmissionIpMaxRequests;
    private final long windowNanos;
    private final Map<String, WindowCounter> ipCounters = new HashMap<>();
    private final Map<String, WindowCounter> accountCounters = new HashMap<>();
    private final Map<String, WindowCounter> resetSubmissionIpCounters = new HashMap<>();

    public PasswordResetRateLimiter(PasswordResetProperties properties) {
        PasswordResetProperties.RateLimit rl = properties.getRateLimit();
        this.ipMaxRequests = rl.getIpMaxRequests();
        this.accountMaxRequests = rl.getAccountMaxRequests();
        this.resetSubmissionIpMaxRequests = rl.getResetSubmissionIpMaxRequests();
        this.windowNanos = Duration.ofMinutes(rl.getWindowMinutes()).toNanos();
    }

    /**
     * Checks IP limit first so a rate-limited IP cannot poison or evict innocent account windows,
     * then checks the hashed account identifier identically for known, unknown, and Google-only emails.
     */
    public boolean allowRequest(String rawOrNormalizedEmail, String clientIp) {
        long now = System.nanoTime();
        String ipKey = normalizeIpKey(clientIp);
        if (!recordAndCheck(ipCounters, ipKey, ipMaxRequests, now)) {
            return false;
        }

        String normalizedEmail = UserService.normalizeEmail(rawOrNormalizedEmail);
        String accountKey = normalizedEmail.length() > MAX_EMAIL_KEY_LENGTH
                ? OVERSIZE_EMAIL_KEY
                : hashIdentifier(normalizedEmail);
        return recordAndCheck(accountCounters, accountKey, accountMaxRequests, now);
    }

    /**
     * Checks and increments the bounded per-IP limit for password reset submission attempts.
     */
    public boolean allowResetSubmission(String clientIp) {
        long now = System.nanoTime();
        String ipKey = normalizeIpKey(clientIp);
        return recordAndCheck(resetSubmissionIpCounters, ipKey, resetSubmissionIpMaxRequests, now);
    }

    /**
     * Resolves client IP using container-verified remoteAddr only (never trusts arbitrary forwarded headers).
     */
    public static String resolveClientIp(HttpServletRequest request) {
        if (request == null || request.getRemoteAddr() == null || request.getRemoteAddr().isBlank()) {
            return "unknown";
        }
        return request.getRemoteAddr().trim();
    }

    public void reset() {
        synchronized (ipCounters) {
            ipCounters.clear();
        }
        synchronized (accountCounters) {
            accountCounters.clear();
        }
        synchronized (resetSubmissionIpCounters) {
            resetSubmissionIpCounters.clear();
        }
    }

    private boolean recordAndCheck(Map<String, WindowCounter> map, String key, int maxRequests, long now) {
        synchronized (map) {
            WindowCounter existing = map.get(key);
            if (existing != null) {
                if (now - existing.windowStartNanos >= windowNanos) {
                    existing.windowStartNanos = now;
                    existing.count = 1;
                    return true;
                }
                existing.count++;
                return existing.count <= maxRequests;
            }

            if (map.size() >= MAX_TRACKED_KEYS) {
                map.entrySet().removeIf(entry -> now - entry.getValue().windowStartNanos >= windowNanos);
                if (map.size() >= MAX_TRACKED_KEYS) {
                    String victimKey = findOldestUnblockedKey(map, maxRequests, now);
                    if (victimKey == null) {
                        // All tracked slots are actively rate-limited: fail closed instead of wiping limits.
                        return false;
                    }
                    map.remove(victimKey);
                }
            }

            map.put(key, new WindowCounter(now, 1));
            return true;
        }
    }

    private static String findOldestUnblockedKey(Map<String, WindowCounter> map, int maxRequests, long now) {
        String victimKey = null;
        long oldestElapsed = -1L;
        for (Map.Entry<String, WindowCounter> entry : map.entrySet()) {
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

    private static String normalizeIpKey(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return "unknown";
        }
        String trimmed = clientIp.trim();
        return trimmed.length() > MAX_IP_KEY_LENGTH ? "invalid-ip" : trimmed;
    }

    private static String hashIdentifier(String normalizedEmail) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(normalizedEmail.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable.", ex);
        }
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
