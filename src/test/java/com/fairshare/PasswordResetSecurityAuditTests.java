package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fairshare.config.PasswordResetConfig;
import com.fairshare.config.PasswordResetProperties;
import com.fairshare.model.AuthProvider;
import com.fairshare.model.ExternalIdentity;
import com.fairshare.model.PasswordResetToken;
import com.fairshare.model.PersistentLogin;
import com.fairshare.model.User;
import com.fairshare.repository.ExternalIdentityRepository;
import com.fairshare.repository.PasswordResetTokenRepository;
import com.fairshare.repository.PersistentLoginRepository;
import com.fairshare.repository.UserRepository;
import com.fairshare.security.AuthRateLimitFilter;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.security.JpaPersistentTokenRepository;
import com.fairshare.security.PasswordAuthenticationSuccessHandler;
import com.fairshare.security.PasswordResetRateLimiter;
import com.fairshare.service.EmailMessage;
import com.fairshare.service.EmailSendResult;
import com.fairshare.service.EmailService;
import com.fairshare.service.InvalidPasswordException;
import com.fairshare.service.InvalidPasswordResetTokenException;
import com.fairshare.service.PasswordResetRequestResult;
import com.fairshare.service.PasswordResetService;
import com.fairshare.service.UserService;
import jakarta.servlet.http.Cookie;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.rememberme.PersistentRememberMeToken;
import org.springframework.security.web.authentication.rememberme.PersistentTokenBasedRememberMeServices;
import org.springframework.security.web.authentication.rememberme.PersistentTokenRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.session.HttpSessionDestroyedEvent;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:fairshare_pwd_reset_audit_test;DB_CLOSE_DELAY=-1",
        "APP_BASE_URL=https://fairshare.test",
        "fairshare.password-reset.cleanup.enabled=false"
})
class PasswordResetSecurityAuditTests {

    private static final Pattern TOKEN_PATTERN =
            Pattern.compile("https://fairshare\\.test/reset-password\\?token=([A-Za-z0-9_-]+)");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PasswordResetService passwordResetService;

    @Autowired
    private PasswordResetTokenRepository tokenRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ExternalIdentityRepository externalIdentityRepository;

    @Autowired
    private PersistentLoginRepository persistentLoginRepository;

    @Autowired
    private JpaPersistentTokenRepository jpaPersistentTokenRepository;

    @Autowired
    private UserService userService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PasswordResetRateLimiter rateLimiter;

    @Autowired
    private AuthRateLimitFilter authRateLimitFilter;

    @Autowired
    private SessionRegistry sessionRegistry;

    @Autowired
    private PasswordAuthenticationSuccessHandler passwordSuccessHandler;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private AuditRecordingEmailService emailService;

    private User alice;

    @TestConfiguration
    static class AuditEmailConfig {
        @Bean
        @Primary
        AuditRecordingEmailService auditRecordingEmailService() {
            return new AuditRecordingEmailService();
        }
    }

    static class AuditRecordingEmailService implements EmailService {
        final List<EmailMessage> sentMessages = new CopyOnWriteArrayList<>();
        final AtomicBoolean enabled = new AtomicBoolean(true);
        volatile RuntimeException failureToThrow;

        void resetState() {
            sentMessages.clear();
            enabled.set(true);
            failureToThrow = null;
        }

        @Override
        public EmailSendResult send(EmailMessage message) {
            RuntimeException ex = failureToThrow;
            if (ex != null) {
                throw ex;
            }
            sentMessages.add(message);
            return EmailSendResult.sent("<audit-msg@brevo.test>");
        }

        @Override
        public boolean isEnabled() {
            return enabled.get();
        }
    }

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        emailService.resetState();
        rateLimiter.reset();
        authRateLimitFilter.reset();
        tokenRepository.deleteAll();
        persistentLoginRepository.deleteAll();
        externalIdentityRepository.deleteAll();
        userRepository.deleteAll();

        alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("OldPassword123")));
    }

    @Test
    void bcryptLimitRejectsOverlongAndMultibytePasswordsConsistentlyWithoutConsumingToken() throws Exception {
        String token = requestAndExtractToken("alice@example.com", "10.1.0.1");

        String ascii73 = "a".repeat(73);
        String multibyte74Bytes = "\u00e9".repeat(37); // 37 chars, 74 UTF-8 bytes
        String ascii72 = "a".repeat(72);
        String emoji72Bytes = "\ud83d\udd12".repeat(18); // 36 Java chars, 72 UTF-8 bytes

        assertThatThrownBy(() -> passwordResetService.resetPassword(token, ascii73))
                .isInstanceOf(InvalidPasswordException.class);
        assertThatThrownBy(() -> passwordResetService.resetPassword(token, multibyte74Bytes))
                .isInstanceOf(InvalidPasswordException.class);
        assertThat(passwordResetService.isTokenValid(token)).isTrue();

        passwordResetService.resetPassword(token, ascii72);
        assertThat(passwordEncoder.matches(ascii72, userRepository.findById(alice.getId()).orElseThrow().getPasswordHash()))
                .isTrue();

        String secondToken = requestAndExtractToken("alice@example.com", "10.1.0.2");
        passwordResetService.resetPassword(secondToken, emoji72Bytes);
        assertThat(passwordEncoder.matches(emoji72Bytes, userRepository.findById(alice.getId()).orElseThrow().getPasswordHash()))
                .isTrue();

        // Registration enforces the exact same 72-char / 72-UTF-8-byte BCrypt limit
        mockMvc.perform(post("/register")
                        .with(csrf())
                        .param("name", "Bob TooLong")
                        .param("email", "bob-long@example.com")
                        .param("password", ascii73))
                .andExpect(status().isOk())
                .andExpect(view().name("register"))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "password"));

        mockMvc.perform(post("/register")
                        .with(csrf())
                        .param("name", "Bob MultiByte")
                        .param("email", "bob-mb@example.com")
                        .param("password", multibyte74Bytes))
                .andExpect(status().isOk())
                .andExpect(view().name("register"))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "password"));

        mockMvc.perform(post("/register")
                        .with(csrf())
                        .param("name", "Bob Valid72")
                        .param("email", "bob-72@example.com")
                        .param("password", ascii72))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        assertThat(userRepository.findByEmail("bob-72@example.com")).isPresent();
    }

    @Test
    void invalidTokenWithShortPasswordThrowsInvalidTokenException() {
        assertThatThrownBy(() -> passwordResetService.resetPassword("nonexistent-token-value", "short"))
                .isInstanceOf(InvalidPasswordResetTokenException.class);
    }

    @Test
    void concurrentIssuanceLeavesExactlyOneActiveToken() throws Exception {
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<PasswordResetRequestResult>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                String ip = "10.2.0." + i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return passwordResetService.requestPasswordReset("alice@example.com", ip);
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<PasswordResetRequestResult> f : futures) {
                assertThat(f.get(10, TimeUnit.SECONDS).status()).isEqualTo(PasswordResetRequestResult.Status.ACCEPTED);
            }
        } finally {
            pool.shutdownNow();
        }

        List<PasswordResetToken> tokens = tokenRepository.findByUserId(alice.getId());
        assertThat(tokens).hasSize(threads);
        long activeCount = tokens.stream()
                .filter(t -> t.getUsedAt() == null && t.getInvalidatedAt() == null)
                .count();
        long invalidatedCount = tokens.stream()
                .filter(t -> t.getInvalidatedAt() != null)
                .count();
        assertThat(activeCount).isEqualTo(1);
        assertThat(invalidatedCount).isEqualTo(threads - 1);
    }

    @Test
    void concurrentIssuanceAndConsumptionRemainConsistentWithoutDeadlocks() throws Exception {
        String initialToken = requestAndExtractToken("alice@example.com", "10.3.0.1");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<Boolean> resetFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    passwordResetService.resetPassword(initialToken, "NewConcurrentPass123");
                    return true;
                } catch (InvalidPasswordResetTokenException ex) {
                    return false;
                }
            });
            Future<PasswordResetRequestResult> issueFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return passwordResetService.requestPasswordReset("alice@example.com", "10.3.0.2");
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            boolean resetSucceeded = resetFuture.get(10, TimeUnit.SECONDS);
            assertThat(issueFuture.get(10, TimeUnit.SECONDS).status())
                    .isEqualTo(PasswordResetRequestResult.Status.ACCEPTED);

            PasswordResetToken storedInitial = tokenRepository
                    .findByTokenHash(PasswordResetService.sha256Hex(initialToken)).orElseThrow();
            User updated = userRepository.findById(alice.getId()).orElseThrow();
            if (resetSucceeded) {
                assertThat(storedInitial.getUsedAt()).isNotNull();
                assertThat(passwordEncoder.matches("NewConcurrentPass123", updated.getPasswordHash())).isTrue();
            } else {
                assertThat(storedInitial.getInvalidatedAt()).isNotNull();
                assertThat(passwordEncoder.matches("OldPassword123", updated.getPasswordHash())).isTrue();
            }
            long activeCount = tokenRepository.findByUserId(alice.getId()).stream()
                    .filter(t -> t.getUsedAt() == null && t.getInvalidatedAt() == null)
                    .count();
            assertThat(activeCount).isLessThanOrEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rateLimiterPreventsBlockedIpPoisoningAndNeverClearsActiveLimitsWhenSaturated() {
        // 1. Blocked IP cannot poison or exhaust a victim's account bucket
        for (int i = 0; i < 10; i++) {
            assertThat(rateLimiter.allowRequest("noise-" + i + "@example.com", "203.0.113.10")).isTrue();
        }
        for (int i = 0; i < 5; i++) {
            assertThat(rateLimiter.allowRequest("victim@example.com", "203.0.113.10")).isFalse();
        }
        for (int i = 0; i < 5; i++) {
            assertThat(rateLimiter.allowRequest("victim@example.com", "203.0.113.11")).isTrue();
        }
        assertThat(rateLimiter.allowRequest("victim@example.com", "203.0.113.12")).isFalse();

        // 2. Filling accountCounters beyond MAX_TRACKED_KEYS must NOT clear blocked victim entry
        for (int i = 0; i < PasswordResetRateLimiter.MAX_TRACKED_KEYS + 500; i++) {
            rateLimiter.allowRequest("flood-" + i + "@example.com", "10.99." + (i / 250) + "." + (i % 250));
        }
        assertThat(rateLimiter.allowRequest("victim@example.com", "198.51.100.77")).isFalse();

        // 3. Filling ipCounters beyond MAX_TRACKED_KEYS must NOT clear an actively blocked IP
        rateLimiter.reset();
        for (int i = 0; i < 10; i++) {
            assertThat(rateLimiter.allowRequest("a" + i + "@example.com", "198.51.100.1")).isTrue();
        }
        assertThat(rateLimiter.allowRequest("over@example.com", "198.51.100.1")).isFalse();
        for (int i = 0; i < PasswordResetRateLimiter.MAX_TRACKED_KEYS + 500; i++) {
            rateLimiter.allowRequest("ipflood@example.com", "10.88." + (i / 250) + "." + (i % 250));
        }
        assertThat(rateLimiter.allowRequest("after-flood@example.com", "198.51.100.1")).isFalse();

        // 4. Case/whitespace normalization inside limiter & spoofed X-Forwarded-For ignored
        rateLimiter.reset();
        for (int i = 0; i < 5; i++) {
            assertThat(rateLimiter.allowRequest("  CaseTest@Example.COM ", "192.0.2." + i)).isTrue();
        }
        assertThat(rateLimiter.allowRequest("casetest@example.com", "192.0.2.99")).isFalse();

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.42");
        request.addHeader("X-Forwarded-For", "1.2.3.4");
        assertThat(PasswordResetRateLimiter.resolveClientIp(request)).isEqualTo("198.51.100.42");

        // 5. Oversized emails share a single bucket and still respect IP limit
        rateLimiter.reset();
        String hugeEmail = "a".repeat(1000) + "@example.com";
        for (int i = 0; i < 5; i++) {
            assertThat(rateLimiter.allowRequest(hugeEmail, "192.0.2.200")).isTrue();
        }
        assertThat(rateLimiter.allowRequest(hugeEmail, "192.0.2.201")).isFalse();
    }

    @Test
    void rateLimiterFailsClosedWhenEveryTrackedSlotIsActivelyBlocked() {
        PasswordResetProperties props = new PasswordResetProperties();
        props.getRateLimit().setAccountMaxRequests(1);
        props.getRateLimit().setIpMaxRequests(100_000);
        props.getRateLimit().setWindowMinutes(15);
        PasswordResetRateLimiter tightLimiter = new PasswordResetRateLimiter(props);

        for (int i = 0; i < PasswordResetRateLimiter.MAX_TRACKED_KEYS; i++) {
            assertThat(tightLimiter.allowRequest("slot-" + i + "@example.com", "10.0.0.1")).isTrue();
        }
        // All 10,000 slots are blocked (count == 1 == maxRequests): new key fails closed, existing stays blocked
        assertThat(tightLimiter.allowRequest("brand-new@example.com", "10.0.0.1")).isFalse();
        assertThat(tightLimiter.allowRequest("slot-0@example.com", "10.0.0.1")).isFalse();
    }

    @Test
    void queuedSupersededExpiredAndConsumedEmailsAreSkippedBeforeSending() throws Exception {
        Queue<Runnable> queue = new ArrayDeque<>();
        PasswordResetProperties props = new PasswordResetProperties();
        props.setAppBaseUrl("https://fairshare.test");
        props.setRequireHttps(true);
        PasswordResetService queuedService = new PasswordResetService(
                userRepository,
                tokenRepository,
                persistentLoginRepository,
                passwordEncoder,
                sessionRegistry,
                emailService,
                queue::add,
                rateLimiter,
                props);

        // 1. Issue T1, then supersede with T2 before draining queue
        transactionTemplate.executeWithoutResult(s -> queuedService.requestPasswordReset("alice@example.com", "10.4.0.1"));
        transactionTemplate.executeWithoutResult(s -> queuedService.requestPasswordReset("alice@example.com", "10.4.0.2"));
        assertThat(queue).hasSize(2);
        while (!queue.isEmpty()) {
            queue.poll().run();
        }
        assertThat(emailService.sentMessages).hasSize(1);
        String activeToken = extractToken(emailService.sentMessages.get(0));
        assertThat(passwordResetService.isTokenValid(activeToken)).isTrue();

        // 2. Issue T3, backdate expiry before draining queue
        emailService.sentMessages.clear();
        transactionTemplate.executeWithoutResult(s -> queuedService.requestPasswordReset("alice@example.com", "10.4.0.3"));
        PasswordResetToken t3 = tokenRepository.findByUserId(alice.getId()).stream()
                .filter(t -> t.getUsedAt() == null && t.getInvalidatedAt() == null)
                .findFirst().orElseThrow();
        backdateToken(t3.getId(), "expires_at", Instant.now().minusSeconds(60));
        while (!queue.isEmpty()) {
            queue.poll().run();
        }
        assertThat(emailService.sentMessages).isEmpty();

        // 3. Issue T4, consume it before draining queue
        transactionTemplate.executeWithoutResult(s -> queuedService.requestPasswordReset("alice@example.com", "10.4.0.4"));
        // Grab T4 from a separate queued task? Run a spy or check active row after replacing T4 with consumed state
        PasswordResetToken t4 = tokenRepository.findByUserId(alice.getId()).stream()
                .filter(t -> t.getUsedAt() == null && t.getInvalidatedAt() == null)
                .findFirst().orElseThrow();
        backdateToken(t4.getId(), "used_at", Instant.now().minusSeconds(1));
        while (!queue.isEmpty()) {
            queue.poll().run();
        }
        assertThat(emailService.sentMessages).isEmpty();
    }

    @Test
    void boundedCleanupDeletesOnlyInactiveTokensBeyondRetentionAndPreservesActiveToken() throws Exception {
        PasswordResetProperties props = new PasswordResetProperties();
        props.setAppBaseUrl("https://fairshare.test");
        props.setRequireHttps(true);
        props.getCleanup().setRetentionMinutes(60);
        props.getCleanup().setBatchSize(3);
        PasswordResetService boundedService = new PasswordResetService(
                userRepository,
                tokenRepository,
                persistentLoginRepository,
                passwordEncoder,
                sessionRegistry,
                emailService,
                Runnable::run,
                rateLimiter,
                props);

        Instant now = Instant.now();
        Instant twoHoursAgo = now.minus(Duration.ofHours(2));
        Instant tenMinAgo = now.minus(Duration.ofMinutes(10));
        Instant inTenMin = now.plus(Duration.ofMinutes(10));

        // 1 active token (must NEVER be deleted)
        PasswordResetToken active = tokenRepository.save(
                new PasswordResetToken(alice, PasswordResetService.sha256Hex("active"), now, inTenMin));

        // 3 recently inactive tokens (within 60-min retention -> preserved)
        PasswordResetToken recentExpired = tokenRepository.save(
                new PasswordResetToken(alice, PasswordResetService.sha256Hex("recent-exp"), twoHoursAgo, tenMinAgo));
        PasswordResetToken recentUsed = tokenRepository.save(
                new PasswordResetToken(alice, PasswordResetService.sha256Hex("recent-used"), now, inTenMin));
        backdateToken(recentUsed.getId(), "used_at", tenMinAgo);
        PasswordResetToken recentInvalidated = tokenRepository.save(
                new PasswordResetToken(alice, PasswordResetService.sha256Hex("recent-inv"), now, inTenMin));
        backdateToken(recentInvalidated.getId(), "invalidated_at", tenMinAgo);

        // 7 old inactive tokens (3 expired, 2 used beyond retention, 2 invalidated beyond retention)
        for (int i = 0; i < 3; i++) {
            tokenRepository.save(new PasswordResetToken(
                    alice, PasswordResetService.sha256Hex("old-exp-" + i), twoHoursAgo.minusSeconds(3600), twoHoursAgo));
        }
        for (int i = 0; i < 2; i++) {
            PasswordResetToken oldUsed = tokenRepository.save(
                    new PasswordResetToken(alice, PasswordResetService.sha256Hex("old-used-" + i), twoHoursAgo, inTenMin));
            backdateToken(oldUsed.getId(), "used_at", twoHoursAgo);
        }
        for (int i = 0; i < 2; i++) {
            PasswordResetToken oldInv = tokenRepository.save(
                    new PasswordResetToken(alice, PasswordResetService.sha256Hex("old-inv-" + i), twoHoursAgo, inTenMin));
            backdateToken(oldInv.getId(), "invalidated_at", twoHoursAgo);
        }

        assertThat(tokenRepository.count()).isEqualTo(11);

        Integer batch1 = transactionTemplate.execute(s -> boundedService.cleanupInactiveTokens());
        Integer batch2 = transactionTemplate.execute(s -> boundedService.cleanupInactiveTokens());
        Integer batch3 = transactionTemplate.execute(s -> boundedService.cleanupInactiveTokens());
        assertThat(batch1).isEqualTo(3);
        assertThat(batch2).isEqualTo(3);
        assertThat(batch3).isEqualTo(1);
        assertThat(passwordResetService.cleanupInactiveTokens()).isZero();

        assertThat(tokenRepository.findById(active.getId())).isPresent();
        assertThat(tokenRepository.findById(recentExpired.getId())).isPresent();
        assertThat(tokenRepository.findById(recentUsed.getId())).isPresent();
        assertThat(tokenRepository.findById(recentInvalidated.getId())).isPresent();
        assertThat(tokenRepository.count()).isEqualTo(4);
        assertThat(passwordResetService.isTokenValid("active")).isTrue();
    }

    @Test
    void resetRevokesGoogleOAuthSessionWhilePreservingGoogleIdentity() throws Exception {
        externalIdentityRepository.save(
                new ExternalIdentity(alice, AuthProvider.GOOGLE, "alice-oauth-sub", "alice@example.com"));

        OidcIdToken idToken = new OidcIdToken(
                "mock-id-token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("sub", "alice-oauth-sub", "email", "alice@example.com", "email_verified", true, "name", "Alice"));
        OidcUser oidcUser = new DefaultOidcUser(List.of(), idToken, "sub");
        FairShareUserDetails oauthPrincipal = new FairShareUserDetails(alice, oidcUser);
        OAuth2AuthenticationToken oauthAuth =
                new OAuth2AuthenticationToken(oauthPrincipal, oauthPrincipal.getAuthorities(), "google");

        MockHttpSession googleSession = new MockHttpSession();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(oauthAuth);
        googleSession.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        sessionRegistry.registerNewSession(googleSession.getId(), oauthPrincipal);

        mockMvc.perform(get("/dashboard").session(googleSession))
                .andExpect(status().isOk());

        String token = requestAndExtractToken("alice@example.com", "10.5.0.1");
        passwordResetService.resetPassword(token, "NewPassAfterOAuth1");

        mockMvc.perform(get("/dashboard").session(googleSession))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?expired"));
        assertThat(externalIdentityRepository.findByProviderAndProviderSubject(AuthProvider.GOOGLE, "alice-oauth-sub"))
                .isPresent();
    }

    @Test
    void concurrentPasswordLoginWithStalePasswordHashIsRejectedAndRevokesRememberMe() throws Exception {
        // Simulate a password login that authenticated against OldPassword123 right before resetPassword committed
        FairShareUserDetails stalePrincipal = new FairShareUserDetails(alice);
        String token = requestAndExtractToken("alice@example.com", "10.6.0.1");
        passwordResetService.resetPassword(token, "BrandNewPass999");

        // Simulate a concurrent legitimate post-reset remember-me token on another device:
        // stale login rejection must preserve it while canceling only this client's cookie.
        persistentLoginRepository.save(new PersistentLogin("post-reset-series", "alice@example.com", "post-reset-token", Instant.now()));
        emailService.sentMessages.clear();

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpSession session = new MockHttpSession();
        request.setSession(session);
        sessionRegistry.registerNewSession(session.getId(), stalePrincipal);
        MockHttpServletResponse response = new MockHttpServletResponse();

        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                stalePrincipal, null, stalePrincipal.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);

        passwordSuccessHandler.onAuthenticationSuccess(request, response, auth);

        assertThat(response.getRedirectedUrl()).isEqualTo("/login?expired");
        assertThat(session.isInvalid()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(persistentLoginRepository.findById("post-reset-series")).isPresent();
        Cookie cleared = response.getCookie("remember-me");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();
        assertThat(sessionRegistry.getSessionInformation(session.getId())).isNull();
        assertThat(emailService.sentMessages).isEmpty();
    }

    @Test
    void rememberMeUpdateTokenRejectsDeletedRowInsteadOfSilentlyAuthenticating() {
        persistentLoginRepository.save(new PersistentLogin("del-series", "alice@example.com", "old-tok", Instant.now()));
        persistentLoginRepository.deleteByUsername("alice@example.com");

        assertThatThrownBy(() -> jpaPersistentTokenRepository.updateToken("del-series", "new-tok", new Date()))
                .isInstanceOf(DataRetrievalFailureException.class);

        // Simulate reset deleting row between getTokenForSeries and updateToken in PersistentTokenBasedRememberMeServices
        PersistentTokenRepository racingRepo = new PersistentTokenRepository() {
            @Override
            public void createNewToken(PersistentRememberMeToken token) {
            }

            @Override
            public void updateToken(String series, String tokenValue, Date lastUsed) {
                jpaPersistentTokenRepository.updateToken(series, tokenValue, lastUsed);
            }

            @Override
            public PersistentRememberMeToken getTokenForSeries(String seriesId) {
                return new PersistentRememberMeToken("alice@example.com", seriesId, "old-tok", new Date());
            }

            @Override
            public void removeUserTokens(String username) {
            }
        };

        PersistentTokenBasedRememberMeServices services = new PersistentTokenBasedRememberMeServices(
                "test-key", userService, racingRepo);
        String raw = URLEncoder.encode("del-series", StandardCharsets.UTF_8)
                + ":" + URLEncoder.encode("old-tok", StandardCharsets.UTF_8);
        String cookieVal = Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("remember-me", cookieVal));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(services.autoLogin(request, response)).isNull();
        Cookie canceled = response.getCookie("remember-me");
        assertThat(canceled).isNotNull();
        assertThat(canceled.getMaxAge()).isZero();
    }

    @Test
    void fairShareUserDetailsEqualsAndHashCodeSatisfyContract() {
        User u1 = userRepository.save(new User("A", "a@example.com", "hash1"));
        User u1Renamed = new User("A2", "a-new@example.com", "hash2");
        setEntityId(u1Renamed, u1.getId());
        User u2 = userRepository.save(new User("B", "b@example.com", "hash3"));
        User transientSameEmail = new User("A-transient", "a@example.com", "hash1");
        User transientSameEmail2 = new User("A-transient2", "a@example.com", "hash2");
        User u1OtherEmailTransient = new User("B-transient", "a@example.com", "hash3");
        setEntityId(u1OtherEmailTransient, u2.getId());

        FairShareUserDetails p1 = new FairShareUserDetails(u1);
        FairShareUserDetails p1NewEmail = new FairShareUserDetails(u1Renamed);
        FairShareUserDetails pNull1 = new FairShareUserDetails(transientSameEmail);
        FairShareUserDetails pNull2 = new FairShareUserDetails(transientSameEmail2);
        FairShareUserDetails p2SameEmail = new FairShareUserDetails(u1OtherEmailTransient);

        assertThat(p1).isEqualTo(p1NewEmail).hasSameHashCodeAs(p1NewEmail);
        assertThat(pNull1).isEqualTo(pNull2).hasSameHashCodeAs(pNull2);
        assertThat(p1).isNotEqualTo(pNull1);
        assertThat(pNull1).isNotEqualTo(p1);
        assertThat(p1).isNotEqualTo(p2SameEmail);
    }

    @Test
    void appBaseUrlAndPasswordResetConfigFailFastOnInvalidConfiguration() {
        assertThat(PasswordResetProperties.validateAndNormalizeBaseUrl("HTTPS://FAIRSHARE.EXAMPLE.COM/", true))
                .isEqualTo("https://fairshare.example.com");
        assertThat(PasswordResetProperties.validateAndNormalizeBaseUrl("https://[::1]:8443/", true))
                .isEqualTo("https://[::1]:8443");

        List<String> invalidProdUrls = List.of(
                "",
                "   ",
                "http://fairshare.example.com",
                "ftp://fairshare.example.com",
                "https://user:pass@fairshare.example.com",
                "https://fairshare.example.com?a=b",
                "https://fairshare.example.com#frag",
                "https://fairshare.example.com:99999",
                "https://fairshare.example.com:abc",
                "https://fairshare.example.com/../reset",
                "https://fairshare.example.com//double",
                "https://fairshare.example.com/a;b",
                "https://fairshare.example.com\\evil"
        );
        for (String badUrl : invalidProdUrls) {
            assertThatThrownBy(() -> PasswordResetProperties.validateAndNormalizeBaseUrl(badUrl, true))
                    .as("Expected failure for APP_BASE_URL=%s", badUrl)
                    .isInstanceOf(IllegalStateException.class);
        }

        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(PasswordResetConfig.class);

        runner.withPropertyValues(
                        "fairshare.password-reset.cleanup.enabled=false",
                        "fairshare.password-reset.app-base-url=http://insecure.example.com",
                        "fairshare.password-reset.require-https=true")
                .run(ctx -> assertThat(ctx).hasFailed());

        runner.withPropertyValues(
                        "fairshare.password-reset.cleanup.enabled=false",
                        "fairshare.password-reset.app-base-url=https://fairshare.example.com",
                        "fairshare.password-reset.token-ttl-minutes=1441")
                .run(ctx -> assertThat(ctx).hasFailed());

        runner.withPropertyValues(
                        "fairshare.password-reset.cleanup.enabled=false",
                        "fairshare.password-reset.app-base-url=https://fairshare.example.com",
                        "fairshare.password-reset.cleanup.batch-size=5001")
                .run(ctx -> assertThat(ctx).hasFailed());

        runner.withPropertyValues(
                        "fairshare.password-reset.cleanup.enabled=false",
                        "fairshare.password-reset.app-base-url=https://fairshare.example.com",
                        "fairshare.password-reset.require-https=true")
                .run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void rollbackDoesNotSendEmailAndHtmlNameIsEscapedAndSecretsAreNotLogged() throws Exception {
        alice.setName("<script>alert(1)</script> Alice");
        userRepository.saveAndFlush(alice);

        // 1. Rolled-back issuance must neither persist token nor dispatch email
        transactionTemplate.executeWithoutResult(status -> {
            passwordResetService.requestPasswordReset("alice@example.com", "10.7.0.1");
            status.setRollbackOnly();
        });
        Thread.sleep(150);
        assertThat(tokenRepository.count()).isZero();
        assertThat(emailService.sentMessages).isEmpty();

        // 2. HTML escaping + no token/hash in toString or logs even when email provider exception contains secret text
        Logger serviceLogger = (Logger) LoggerFactory.getLogger(PasswordResetService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        serviceLogger.addAppender(appender);
        try {
            String rawToken = requestAndExtractToken("alice@example.com", "10.7.0.2");
            EmailMessage sent = emailService.sentMessages.get(0);
            assertThat(sent.htmlContent()).doesNotContain("<script>");
            assertThat(sent.htmlContent()).contains("&lt;script&gt;alert(1)&lt;/script&gt;");

            PasswordResetToken stored = tokenRepository.findByTokenHash(PasswordResetService.sha256Hex(rawToken)).orElseThrow();
            assertThat(stored.toString()).doesNotContain(rawToken).doesNotContain(stored.getTokenHash());

            emailService.failureToThrow = new RuntimeException("LeakTestSecret=" + rawToken);
            passwordResetService.requestPasswordReset("alice@example.com", "10.7.0.3");
            await().atMost(Duration.ofSeconds(3)).until(() -> appender.list.stream()
                    .anyMatch(e -> e.getFormattedMessage().contains("Unexpected error sending password reset email")));

            String allLogs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (a, b) -> a + "\n" + b);
            assertThat(allLogs).doesNotContain(rawToken);
            assertThat(allLogs).doesNotContain(stored.getTokenHash());
            assertThat(allLogs).doesNotContain("LeakTestSecret");
        } finally {
            serviceLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void sessionRegistryRemovesEntriesOnSessionDestroyedEvent() {
        FairShareUserDetails principal = new FairShareUserDetails(alice);
        MockHttpSession session = new MockHttpSession();
        sessionRegistry.registerNewSession(session.getId(), principal);
        assertThat(sessionRegistry.getSessionInformation(session.getId())).isNotNull();

        eventPublisher.publishEvent(new HttpSessionDestroyedEvent(session));

        assertThat(sessionRegistry.getSessionInformation(session.getId())).isNull();
        assertThat(sessionRegistry.getAllSessions(principal, true)).isEmpty();
    }

    private String requestAndExtractToken(String email, String ip) {
        int before = emailService.sentMessages.size();
        PasswordResetRequestResult result = passwordResetService.requestPasswordReset(email, ip);
        assertThat(result.status()).isEqualTo(PasswordResetRequestResult.Status.ACCEPTED);
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() > before);
        return extractToken(emailService.sentMessages.get(emailService.sentMessages.size() - 1));
    }

    private String extractToken(EmailMessage message) {
        Matcher matcher = TOKEN_PATTERN.matcher(message.textContent());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private void backdateToken(Long tokenId, String column, Instant timestamp) throws Exception {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE password_reset_tokens SET " + column + " = ? WHERE id = ?")) {
            ps.setTimestamp(1, Timestamp.from(timestamp));
            ps.setLong(2, tokenId);
            ps.executeUpdate();
        }
    }

    private static void setEntityId(User user, Long id) {
        try {
            var field = User.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(user, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
