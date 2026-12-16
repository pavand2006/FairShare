package com.fairshare.config;

import com.fairshare.service.PasswordResetService;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(PasswordResetProperties.class)
public class PasswordResetConfig {

    private static final long MAX_TOKEN_TTL_MINUTES = 1_440L;
    private static final long MAX_RATE_LIMIT_WINDOW_MINUTES = 1_440L;
    private static final int MAX_CLEANUP_BATCH_SIZE = 5_000;

    public PasswordResetConfig(PasswordResetProperties properties) {
        // Fail fast on invalid APP_BASE_URL (or non-HTTPS APP_BASE_URL in production)
        properties.getNormalizedBaseUrl();
        if (properties.getTokenTtlMinutes() <= 0 || properties.getTokenTtlMinutes() > MAX_TOKEN_TTL_MINUTES) {
            throw new IllegalStateException("Password reset token TTL must be between 1 and 1440 minutes.");
        }
        PasswordResetProperties.RateLimit rateLimit = properties.getRateLimit();
        if (rateLimit.getIpMaxRequests() <= 0
                || rateLimit.getAccountMaxRequests() <= 0
                || rateLimit.getResetSubmissionIpMaxRequests() <= 0
                || rateLimit.getWindowMinutes() <= 0
                || rateLimit.getWindowMinutes() > MAX_RATE_LIMIT_WINDOW_MINUTES) {
            throw new IllegalStateException("Password reset rate-limit settings must be positive (window max 1440 minutes).");
        }
        PasswordResetProperties.Cleanup cleanup = properties.getCleanup();
        if (cleanup.getRetentionMinutes() < 0
                || cleanup.getBatchSize() <= 0
                || cleanup.getBatchSize() > MAX_CLEANUP_BATCH_SIZE
                || cleanup.getIntervalMs() <= 0
                || cleanup.getInitialDelayMs() < 0) {
            throw new IllegalStateException("Password reset cleanup settings are invalid.");
        }
    }

    @Bean(name = "passwordResetEmailExecutor")
    public Executor passwordResetEmailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(32);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setThreadNamePrefix("pwd-reset-mail-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }

    @Component
    @ConditionalOnProperty(name = "fairshare.password-reset.cleanup.enabled", havingValue = "true", matchIfMissing = true)
    static class TokenCleanupScheduler {

        private static final Logger log = LoggerFactory.getLogger(TokenCleanupScheduler.class);

        private final PasswordResetService passwordResetService;

        TokenCleanupScheduler(PasswordResetService passwordResetService) {
            this.passwordResetService = passwordResetService;
        }

        @Scheduled(
                fixedDelayString = "${fairshare.password-reset.cleanup.interval-ms:3600000}",
                initialDelayString = "${fairshare.password-reset.cleanup.initial-delay-ms:60000}"
        )
        void cleanUpExpiredAndInactiveTokens() {
            try {
                int deleted = passwordResetService.cleanupInactiveTokens();
                if (deleted > 0) {
                    log.info("Cleaned up {} inactive password reset token(s).", deleted);
                }
            } catch (RuntimeException ex) {
                log.warn("Password reset token cleanup failed ({})", ex.getClass().getSimpleName());
            }
        }
    }
}
