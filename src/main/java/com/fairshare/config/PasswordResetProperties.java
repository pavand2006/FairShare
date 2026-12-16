package com.fairshare.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "fairshare.password-reset")
public class PasswordResetProperties {

    private String appBaseUrl = "http://localhost:8080";
    private boolean requireHttps = false;
    private long tokenTtlMinutes = 15;
    private RateLimit rateLimit = new RateLimit();
    private Cleanup cleanup = new Cleanup();

    public String getAppBaseUrl() {
        return appBaseUrl;
    }

    public void setAppBaseUrl(String appBaseUrl) {
        this.appBaseUrl = appBaseUrl;
    }

    public boolean isRequireHttps() {
        return requireHttps;
    }

    public void setRequireHttps(boolean requireHttps) {
        this.requireHttps = requireHttps;
    }

    public long getTokenTtlMinutes() {
        return tokenTtlMinutes;
    }

    public void setTokenTtlMinutes(long tokenTtlMinutes) {
        this.tokenTtlMinutes = tokenTtlMinutes;
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    public void setRateLimit(RateLimit rateLimit) {
        this.rateLimit = rateLimit;
    }

    public Cleanup getCleanup() {
        return cleanup;
    }

    public void setCleanup(Cleanup cleanup) {
        this.cleanup = cleanup;
    }

    public String getNormalizedBaseUrl() {
        return validateAndNormalizeBaseUrl(appBaseUrl, requireHttps);
    }

    public static String validateAndNormalizeBaseUrl(String rawUrl, boolean requireHttps) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalStateException("APP_BASE_URL (fairshare.password-reset.app-base-url) must be configured.");
        }
        String trimmed = rawUrl.trim();
        if (containsControlOrBackslash(trimmed)) {
            throw new IllegalStateException("APP_BASE_URL contains invalid characters.");
        }

        URI uri;
        try {
            uri = URI.create(trimmed).parseServerAuthority();
        } catch (IllegalArgumentException | URISyntaxException ex) {
            throw new IllegalStateException("APP_BASE_URL is not a valid absolute URL.");
        }

        String scheme = uri.getScheme();
        if (scheme == null || (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))) {
            throw new IllegalStateException("APP_BASE_URL must use http or https scheme.");
        }
        String normalizedScheme = scheme.toLowerCase(Locale.ROOT);
        if (requireHttps && !"https".equals(normalizedScheme)) {
            throw new IllegalStateException("APP_BASE_URL must use HTTPS in production.");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalStateException("APP_BASE_URL must include a valid host.");
        }
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) {
            throw new IllegalStateException("APP_BASE_URL must use a valid TCP port.");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalStateException("APP_BASE_URL must not contain userinfo, query parameters, or fragments.");
        }

        String rawPath = uri.getRawPath();
        String normalizedPath = "";
        if (rawPath != null && !rawPath.isEmpty()) {
            if (rawPath.contains("..") || rawPath.contains("//") || rawPath.contains(";")) {
                throw new IllegalStateException("APP_BASE_URL path must not contain traversal or ambiguous segments.");
            }
            normalizedPath = rawPath;
            while (normalizedPath.endsWith("/")) {
                normalizedPath = normalizedPath.substring(0, normalizedPath.length() - 1);
            }
        }

        String normalizedHost = uri.getHost().toLowerCase(Locale.ROOT);
        String portSuffix = port != -1 ? ":" + port : "";
        return normalizedScheme + "://" + normalizedHost + portSuffix + normalizedPath;
    }

    private static boolean containsControlOrBackslash(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch <= 0x1F || ch == 0x7F || ch == '\\') {
                return true;
            }
        }
        return false;
    }

    public static class RateLimit {
        private int ipMaxRequests = 10;
        private int accountMaxRequests = 5;
        private int resetSubmissionIpMaxRequests = 10;
        private long windowMinutes = 15;

        public int getIpMaxRequests() {
            return ipMaxRequests;
        }

        public void setIpMaxRequests(int ipMaxRequests) {
            this.ipMaxRequests = ipMaxRequests;
        }

        public int getAccountMaxRequests() {
            return accountMaxRequests;
        }

        public void setAccountMaxRequests(int accountMaxRequests) {
            this.accountMaxRequests = accountMaxRequests;
        }

        public int getResetSubmissionIpMaxRequests() {
            return resetSubmissionIpMaxRequests;
        }

        public void setResetSubmissionIpMaxRequests(int resetSubmissionIpMaxRequests) {
            this.resetSubmissionIpMaxRequests = resetSubmissionIpMaxRequests;
        }

        public long getWindowMinutes() {
            return windowMinutes;
        }

        public void setWindowMinutes(long windowMinutes) {
            this.windowMinutes = windowMinutes;
        }
    }

    public static class Cleanup {
        private boolean enabled = true;
        private long retentionMinutes = 60;
        private int batchSize = 500;
        private long intervalMs = 3_600_000L;
        private long initialDelayMs = 60_000L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getRetentionMinutes() {
            return retentionMinutes;
        }

        public void setRetentionMinutes(long retentionMinutes) {
            this.retentionMinutes = retentionMinutes;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public long getIntervalMs() {
            return intervalMs;
        }

        public void setIntervalMs(long intervalMs) {
            this.intervalMs = intervalMs;
        }

        public long getInitialDelayMs() {
            return initialDelayMs;
        }

        public void setInitialDelayMs(long initialDelayMs) {
            this.initialDelayMs = initialDelayMs;
        }
    }
}
