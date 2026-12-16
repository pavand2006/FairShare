package com.fairshare.service;

import com.fairshare.config.PasswordResetProperties;
import com.fairshare.model.PasswordResetToken;
import com.fairshare.model.User;
import com.fairshare.repository.PasswordResetTokenRepository;
import com.fairshare.repository.PersistentLoginRepository;
import com.fairshare.repository.UserRepository;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.security.PasswordResetRateLimiter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;

@Service
public class PasswordResetService {

    public static final String EMAIL_SUBJECT = "Reset your FairShare password";
    private static final int TOKEN_BYTE_LENGTH = 32; // 256 bits
    private static final int MAX_RAW_TOKEN_LENGTH = 128;
    private static final int MAX_EMAIL_LENGTH = 255;

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    private final SecureRandom secureRandom = new SecureRandom();
    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PersistentLoginRepository persistentLoginRepository;
    private final PasswordEncoder passwordEncoder;
    private final SessionRegistry sessionRegistry;
    private final EmailService emailService;
    private final Executor passwordResetEmailExecutor;
    private final PasswordResetRateLimiter rateLimiter;
    private final PasswordResetProperties properties;
    private final TransactionTemplate requiresNewTransactionTemplate;
    private final Semaphore emailSlotSemaphore;
    private final String normalizedBaseUrl;

    public PasswordResetService(
            UserRepository userRepository,
            PasswordResetTokenRepository tokenRepository,
            PersistentLoginRepository persistentLoginRepository,
            PasswordEncoder passwordEncoder,
            SessionRegistry sessionRegistry,
            EmailService emailService,
            @Qualifier("passwordResetEmailExecutor") Executor passwordResetEmailExecutor,
            PasswordResetRateLimiter rateLimiter,
            PasswordResetProperties properties) {
        this(
                userRepository,
                tokenRepository,
                persistentLoginRepository,
                passwordEncoder,
                sessionRegistry,
                emailService,
                passwordResetEmailExecutor,
                rateLimiter,
                properties,
                null);
    }

    @Autowired
    public PasswordResetService(
            UserRepository userRepository,
            PasswordResetTokenRepository tokenRepository,
            PersistentLoginRepository persistentLoginRepository,
            PasswordEncoder passwordEncoder,
            SessionRegistry sessionRegistry,
            EmailService emailService,
            @Qualifier("passwordResetEmailExecutor") Executor passwordResetEmailExecutor,
            PasswordResetRateLimiter rateLimiter,
            PasswordResetProperties properties,
            TransactionTemplate transactionTemplate) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.persistentLoginRepository = persistentLoginRepository;
        this.passwordEncoder = passwordEncoder;
        this.sessionRegistry = sessionRegistry;
        this.emailService = emailService;
        this.passwordResetEmailExecutor = passwordResetEmailExecutor;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.requiresNewTransactionTemplate = createRequiresNewTemplate(transactionTemplate);
        this.emailSlotSemaphore = createSlotSemaphore(passwordResetEmailExecutor);
        this.normalizedBaseUrl = properties.getNormalizedBaseUrl();
    }

    @Transactional
    public PasswordResetRequestResult requestPasswordReset(String rawEmail, String clientIp) {
        String normalizedEmail = UserService.normalizeEmail(rawEmail);

        if (!rateLimiter.allowRequest(normalizedEmail, clientIp)) {
            return PasswordResetRequestResult.rateLimited();
        }

        // Perform token generation and SHA-256 hashing unconditionally to reduce timing variance
        String rawToken = generateRawToken();
        String tokenHash = sha256Hex(rawToken);

        if (normalizedEmail.isBlank() || normalizedEmail.length() > MAX_EMAIL_LENGTH) {
            return PasswordResetRequestResult.accepted();
        }

        Optional<User> candidate = userRepository.findByEmail(normalizedEmail);
        if (candidate.isEmpty()) {
            return PasswordResetRequestResult.accepted();
        }

        User user = userRepository.findByIdForUpdate(candidate.get().getId()).orElse(null);
        if (user == null || !user.hasPassword()) {
            // Never create tokens or enable password auth for Google-only accounts
            return PasswordResetRequestResult.accepted();
        }

        boolean emailEnabled = emailService.isEnabled();
        boolean slotAcquired = false;
        if (emailEnabled && emailSlotSemaphore != null) {
            slotAcquired = emailSlotSemaphore.tryAcquire();
            if (!slotAcquired) {
                log.warn("Password reset email executor saturated; preserving existing active token for {}",
                        NoOpEmailService.maskRecipient(user.getEmail()));
                return PasswordResetRequestResult.accepted();
            }
        }

        Instant now = Instant.now();
        long ttlMinutes = properties.getTokenTtlMinutes();
        Instant expiresAt = now.plus(Duration.ofMinutes(ttlMinutes));

        List<Long> previousActiveIds = emailEnabled
                ? tokenRepository.findActiveTokenIdsForUser(user.getId(), now)
                : List.of();
        tokenRepository.invalidateOutstandingTokensForUser(user.getId(), now);
        tokenRepository.saveAndFlush(new PasswordResetToken(user, tokenHash, now, expiresAt));

        String resetUrl = normalizedBaseUrl + "/reset-password?token=" + rawToken;
        String recipientName = (user.getName() != null && !user.getName().isBlank())
                ? user.getName().trim()
                : "there";
        PasswordResetEmailEvent event = new PasswordResetEmailEvent(
                user.getEmail(),
                recipientName,
                resetUrl,
                tokenHash,
                expiresAt,
                ttlMinutes);

        AtomicBoolean released = new AtomicBoolean(!slotAcquired);
        Runnable releaseOnce = () -> {
            if (emailSlotSemaphore != null && released.compareAndSet(false, true)) {
                emailSlotSemaphore.release();
            }
        };
        Long userId = user.getId();
        scheduleAfterCommit(
                () -> dispatchResetEmailAsync(event, userId, previousActiveIds, now, releaseOnce),
                releaseOnce);
        return PasswordResetRequestResult.accepted();
    }

    @Transactional(readOnly = true)
    public boolean isTokenValid(String rawToken) {
        if (!isRawTokenWellFormed(rawToken)) {
            return false;
        }
        String tokenHash = sha256Hex(rawToken);
        Instant now = Instant.now();
        return tokenRepository.findByTokenHash(tokenHash)
                .filter(t -> t.getUsedAt() == null)
                .filter(t -> t.getInvalidatedAt() == null)
                .filter(t -> t.getExpiresAt().isAfter(now))
                .map(PasswordResetToken::getUser)
                .map(User::hasPassword)
                .orElse(false);
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        if (!isRawTokenWellFormed(rawToken)) {
            throw new InvalidPasswordResetTokenException();
        }

        String tokenHash = sha256Hex(rawToken);
        Long userId = tokenRepository.findUserIdByTokenHash(tokenHash)
                .orElseThrow(InvalidPasswordResetTokenException::new);

        // Lock User row first to match requestPasswordReset lock order and avoid deadlocks
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(InvalidPasswordResetTokenException::new);
        if (!user.hasPassword()) {
            throw new InvalidPasswordResetTokenException();
        }

        Instant now = Instant.now();
        if (!tokenRepository.existsActiveByTokenHash(tokenHash, now)) {
            throw new InvalidPasswordResetTokenException();
        }

        // Validate password policy only after confirming token validity so invalid tokens do not leak policy checks
        // and invalid passwords do not consume a valid token.
        UserService.validatePassword(newPassword);

        int updated = tokenRepository.markUsedIfValid(tokenHash, now);
        if (updated != 1) {
            throw new InvalidPasswordResetTokenException();
        }

        tokenRepository.invalidateOutstandingTokensForUser(userId, now);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.incrementSessionVersion();
        userRepository.saveAndFlush(user);

        persistentLoginRepository.deleteByUsername(user.getEmail());

        FairShareUserDetails principal = new FairShareUserDetails(user);
        scheduleAfterCommit(() -> expireActiveSessions(principal), () -> {});
    }

    /**
     * Deletes a bounded batch of expired, consumed, or invalidated tokens older than the configured retention
     * window while strictly preserving all active tokens.
     */
    @Transactional
    public int cleanupInactiveTokens() {
        Instant now = Instant.now();
        Instant cutoff = now.minus(Duration.ofMinutes(properties.getCleanup().getRetentionMinutes()));
        int batchSize = properties.getCleanup().getBatchSize();

        List<Long> candidateIds = tokenRepository.findInactiveTokenIdsForCleanup(
                cutoff, now, PageRequest.of(0, batchSize));
        if (candidateIds.isEmpty()) {
            return 0;
        }
        return tokenRepository.deleteInactiveByIds(candidateIds, cutoff, now);
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable.", ex);
        }
    }

    private String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private boolean isRawTokenWellFormed(String rawToken) {
        return rawToken != null && !rawToken.isBlank() && rawToken.length() <= MAX_RAW_TOKEN_LENGTH;
    }

    private static TransactionTemplate createRequiresNewTemplate(TransactionTemplate source) {
        if (source == null || source.getTransactionManager() == null) {
            return null;
        }
        PlatformTransactionManager txManager = source.getTransactionManager();
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    private static Semaphore createSlotSemaphore(Executor executor) {
        if (executor instanceof ThreadPoolTaskExecutor taskExecutor) {
            long totalSlots = (long) taskExecutor.getMaxPoolSize() + taskExecutor.getQueueCapacity();
            int permits = (int) Math.max(1L, Math.min(totalSlots, Integer.MAX_VALUE));
            return new Semaphore(permits);
        }
        return null;
    }

    private void scheduleAfterCommit(Runnable action, Runnable onNotCommitted) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }

                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        onNotCommitted.run();
                    }
                }
            });
        } else {
            action.run();
        }
    }

    private void dispatchResetEmailAsync(
            PasswordResetEmailEvent event,
            Long userId,
            List<Long> previousActiveIds,
            Instant issuedAt,
            Runnable releaseOnce) {
        if (!emailService.isEnabled()) {
            releaseOnce.run();
            return;
        }
        try {
            passwordResetEmailExecutor.execute(() -> {
                try {
                    sendResetEmailSafely(event);
                } finally {
                    releaseOnce.run();
                }
            });
        } catch (RejectedExecutionException ex) {
            releaseOnce.run();
            log.warn("Password reset email dropped due to executor saturation for {}",
                    NoOpEmailService.maskRecipient(event.recipientEmail()));
            recoverFromRejectedDispatch(userId, event.tokenHash(), previousActiveIds, issuedAt);
        } catch (RuntimeException ex) {
            releaseOnce.run();
            log.warn("Unable to schedule password reset email for {} ({})",
                    NoOpEmailService.maskRecipient(event.recipientEmail()),
                    ex.getClass().getSimpleName());
            recoverFromRejectedDispatch(userId, event.tokenHash(), previousActiveIds, issuedAt);
        }
    }

    private void recoverFromRejectedDispatch(
            Long userId,
            String unsentTokenHash,
            List<Long> previousActiveIds,
            Instant issuedAt) {
        if (requiresNewTransactionTemplate == null) {
            return;
        }
        try {
            requiresNewTransactionTemplate.executeWithoutResult(status -> {
                if (userRepository.findByIdForUpdate(userId).isEmpty()) {
                    return;
                }
                int deleted = tokenRepository.deleteUnsentTokenIfStillActive(unsentTokenHash);
                if (deleted == 1 && previousActiveIds != null && !previousActiveIds.isEmpty()) {
                    tokenRepository.restoreTokensInvalidatedAt(previousActiveIds, issuedAt, Instant.now());
                }
            });
        } catch (RuntimeException ex) {
            log.warn("Unable to roll back unsent password reset token after dispatch rejection ({})",
                    ex.getClass().getSimpleName());
        }
    }

    private void sendResetEmailSafely(PasswordResetEmailEvent event) {
        try {
            if (!emailService.isEnabled()) {
                return;
            }
            Instant now = Instant.now();
            if (!event.expiresAt().isAfter(now)) {
                log.debug("Skipping expired queued password reset email for {}",
                        NoOpEmailService.maskRecipient(event.recipientEmail()));
                return;
            }
            if (!tokenRepository.existsActiveByTokenHash(event.tokenHash(), now)) {
                log.debug("Skipping superseded or consumed queued password reset email for {}",
                        NoOpEmailService.maskRecipient(event.recipientEmail()));
                return;
            }
            EmailMessage message = new EmailMessage(
                    event.recipientEmail(),
                    event.recipientName(),
                    EMAIL_SUBJECT,
                    renderHtml(event),
                    renderText(event));
            EmailSendResult result = emailService.send(message);
            if (!result.isSent() && result.status() == EmailSendResult.Status.FAILED) {
                log.warn("Password reset email delivery failed for {}: {}",
                        NoOpEmailService.maskRecipient(event.recipientEmail()),
                        result.errorReason());
            }
        } catch (Exception ex) {
            log.warn("Unexpected error sending password reset email for {} ({})",
                    NoOpEmailService.maskRecipient(event.recipientEmail()),
                    ex.getClass().getSimpleName());
        }
    }

    private void expireActiveSessions(FairShareUserDetails principal) {
        List<SessionInformation> sessions = sessionRegistry.getAllSessions(principal, false);
        for (SessionInformation info : sessions) {
            info.expireNow();
        }
    }

    private String renderHtml(PasswordResetEmailEvent event) {
        String safeName = HtmlUtils.htmlEscape(event.recipientName());
        String safeUrl = HtmlUtils.htmlEscape(event.resetUrl());
        long ttl = event.ttlMinutes();

        return """
                <!DOCTYPE html>
                <html lang="en">
                <body style="margin:0;padding:24px;background-color:#F8FAF9;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;color:#17221E;">
                  <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="max-width:560px;margin:0 auto;background-color:#FFFFFF;border:1px solid #D9E6DF;border-radius:12px;overflow:hidden;">
                    <tr>
                      <td style="background-color:#123D30;padding:20px 24px;color:#FFFFFF;">
                        <div style="font-size:18px;font-weight:700;letter-spacing:-0.01em;">FairShare</div>
                        <div style="font-size:13px;color:#E7F2EC;margin-top:4px;">Password Reset</div>
                      </td>
                    </tr>
                    <tr>
                      <td style="padding:24px;">
                        <h1 style="margin:0 0 12px;font-size:20px;color:#123D30;">Reset your FairShare password</h1>
                        <p style="margin:0 0 16px;font-size:15px;line-height:1.5;">Hi %s,</p>
                        <p style="margin:0 0 18px;font-size:15px;line-height:1.5;">We received a request to reset the password for your FairShare account. This link expires in %d minutes and can only be used once.</p>
                        <p style="margin:0 0 20px;">
                          <a href="%s" style="display:inline-block;background-color:#16805D;color:#FFFFFF;text-decoration:none;font-weight:600;padding:12px 20px;border-radius:8px;">Reset password</a>
                        </p>
                        <p style="margin:0 0 10px;font-size:13px;line-height:1.5;color:#4B5E56;">If the button does not work, copy and paste this link into your browser:</p>
                        <p style="margin:0 0 18px;font-size:12px;line-height:1.5;word-break:break-all;color:#123D30;">%s</p>
                        <p style="margin:0;font-size:13px;line-height:1.5;color:#4B5E56;">If you did not request a password reset, you can safely ignore this email. Your password will remain unchanged.</p>
                      </td>
                    </tr>
                  </table>
                </body>
                </html>
                """.formatted(safeName, ttl, safeUrl, safeUrl);
    }

    private String renderText(PasswordResetEmailEvent event) {
        return """
                FairShare Password Reset

                Hi %s,

                We received a request to reset the password for your FairShare account.
                Use the link below within %d minutes (single-use):

                %s

                If you did not request a password reset, you can safely ignore this email. Your password will remain unchanged.
                """.formatted(event.recipientName(), event.ttlMinutes(), event.resetUrl());
    }

    private record PasswordResetEmailEvent(
            String recipientEmail,
            String recipientName,
            String resetUrl,
            String tokenHash,
            Instant expiresAt,
            long ttlMinutes) {

        @Override
        public String toString() {
            return "PasswordResetEmailEvent{recipient=" + NoOpEmailService.maskRecipient(recipientEmail) + "}";
        }
    }
}
