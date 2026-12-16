package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fairshare.config.EmailConfig;
import com.fairshare.config.EmailProperties;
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
import com.fairshare.security.FairShareOidcUserService;
import com.fairshare.security.FairShareRememberMeServices;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.security.JpaPersistentTokenRepository;
import com.fairshare.security.OAuth2AuthenticationSuccessHandler;
import com.fairshare.security.PasswordResetRateLimiter;
import com.fairshare.service.BrevoEmailService;
import com.fairshare.service.EmailMessage;
import com.fairshare.service.EmailSendResult;
import com.fairshare.service.EmailService;
import com.fairshare.service.PasswordResetRequestResult;
import com.fairshare.service.PasswordResetService;
import com.fairshare.service.UserService;
import jakarta.servlet.http.Cookie;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.RememberMeServices;
import org.springframework.security.web.authentication.rememberme.CookieTheftException;
import org.springframework.security.web.authentication.rememberme.PersistentRememberMeToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:fairshare_stage01721_test;DB_CLOSE_DELAY=-1",
        "APP_BASE_URL=https://fairshare.test",
        "fairshare.password-reset.cleanup.enabled=false"
})
class SecurityHardeningStage01721Tests {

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
    private RememberMeServices rememberMeServices;

    @Autowired
    private OAuth2AuthenticationSuccessHandler oauth2SuccessHandler;

    @Autowired
    private FairShareOidcUserService fairShareOidcUserService;

    @Autowired
    private SessionRegistry sessionRegistry;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PasswordResetRateLimiter resetRateLimiter;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private StageEmailService emailService;

    @Autowired
    private UserService userService;

    private User alice;

    @TestConfiguration
    static class StageEmailConfig {
        @Bean
        @Primary
        StageEmailService stage01721EmailService() {
            return new StageEmailService();
        }
    }

    static class StageEmailService implements EmailService {
        final List<EmailMessage> sentMessages = new CopyOnWriteArrayList<>();
        final AtomicBoolean enabled = new AtomicBoolean(true);
        volatile Runnable onSendHook;

        void resetState() {
            sentMessages.clear();
            enabled.set(true);
            onSendHook = null;
        }

        @Override
        public EmailSendResult send(EmailMessage message) {
            Runnable hook = onSendHook;
            if (hook != null) {
                hook.run();
            }
            sentMessages.add(message);
            return EmailSendResult.sent("<stage-msg@brevo.test>");
        }

        @Override
        public boolean isEnabled() {
            return enabled.get();
        }
    }

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        emailService.resetState();
        resetRateLimiter.reset();
        tokenRepository.deleteAll();
        persistentLoginRepository.deleteAll();
        externalIdentityRepository.deleteAll();
        userRepository.deleteAll();

        alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("OldPassword123")));
    }

    @Test
    void authRateLimitFilterNeverClearsActiveLimitsAndFailsClosedWhenFull() throws Exception {
        AuthRateLimitFilter filter = new AuthRateLimitFilter(2, 60);

        // Block 198.51.100.1 on POST /login
        assertThat(invokeFilter(filter, "POST", "/login", "198.51.100.1")).isEqualTo(200);
        assertThat(invokeFilter(filter, "POST", "/login", "198.51.100.1")).isEqualTo(200);
        assertThat(invokeFilter(filter, "POST", "/login", "198.51.100.1")).isEqualTo(429);

        // Flood beyond MAX_TRACKED_KEYS with distinct IPs — blocked IP must remain blocked
        for (int i = 0; i < AuthRateLimitFilter.MAX_TRACKED_KEYS + 500; i++) {
            invokeFilter(filter, "POST", "/login", "10.50." + (i / 250) + "." + (i % 250));
        }
        assertThat(invokeFilter(filter, "POST", "/login", "198.51.100.1")).isEqualTo(429);

        // Non-POST and unrelated paths bypass filter
        assertThat(invokeFilter(filter, "GET", "/login", "198.51.100.1")).isEqualTo(200);
        assertThat(invokeFilter(filter, "POST", "/groups", "198.51.100.1")).isEqualTo(200);

        // Full saturation with every slot actively blocked fails closed instead of clearing
        AuthRateLimitFilter tightFilter = new AuthRateLimitFilter(1, 60);
        for (int i = 0; i < AuthRateLimitFilter.MAX_TRACKED_KEYS; i++) {
            assertThat(invokeFilter(tightFilter, "POST", "/register", "10.60." + (i / 250) + "." + (i % 250)))
                    .isEqualTo(200);
        }
        assertThat(invokeFilter(tightFilter, "POST", "/register", "203.0.113.250")).isEqualTo(429);
        assertThat(invokeFilter(tightFilter, "POST", "/register", "10.60.0.0")).isEqualTo(429);
    }

    @Test
    void sessionVersionIncrementsOnResetAndFilterRejectsStaleSessionEvenWithoutSessionRegistryExpiry() throws Exception {
        assertThat(alice.getSessionVersion()).isZero();
        FairShareUserDetails stalePrincipal = new FairShareUserDetails(alice);
        assertThat(stalePrincipal.getSessionVersion()).isZero();

        // Simulate a session that survived in Tomcat / was NOT marked expired in SessionRegistry
        MockHttpSession staleSession = new MockHttpSession();
        SecurityContext staleContext = SecurityContextHolder.createEmptyContext();
        staleContext.setAuthentication(new UsernamePasswordAuthenticationToken(
                stalePrincipal, null, stalePrincipal.getAuthorities()));
        staleSession.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, staleContext);
        sessionRegistry.registerNewSession(staleSession.getId(), stalePrincipal);

        mockMvc.perform(get("/dashboard").session(staleSession))
                .andExpect(status().isOk());

        // Reset increments session_version 0 -> 1
        String token = requestAndExtractToken("alice@example.com", "10.1.0.1");
        passwordResetService.resetPassword(token, "NewPassword456");
        User reloaded = userRepository.findById(alice.getId()).orElseThrow();
        assertThat(reloaded.getSessionVersion()).isEqualTo(1L);

        // Even if SessionRegistry does NOT mark staleSession expired (simulating restart/race),
        // SessionVersionValidationFilter still rejects it and preserves a new post-reset remember-me token.
        sessionRegistry.registerNewSession(staleSession.getId(), stalePrincipal);
        persistentLoginRepository.save(new PersistentLogin("new-dev-series", "alice@example.com", "new-dev-token", Instant.now()));

        mockMvc.perform(get("/dashboard").session(staleSession))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?expired"));
        assertThat(persistentLoginRepository.findById("new-dev-series")).isPresent();

        // Fresh session with sessionVersion=1 succeeds
        FairShareUserDetails freshPrincipal = new FairShareUserDetails(reloaded);
        MockHttpSession freshSession = new MockHttpSession();
        SecurityContext freshContext = SecurityContextHolder.createEmptyContext();
        freshContext.setAuthentication(new UsernamePasswordAuthenticationToken(
                freshPrincipal, null, freshPrincipal.getAuthorities()));
        freshSession.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, freshContext);
        sessionRegistry.registerNewSession(freshSession.getId(), freshPrincipal);

        mockMvc.perform(get("/dashboard").session(freshSession))
                .andExpect(status().isOk());
    }

    @Test
    void staleRememberMeAndOAuthLoginsCannotIssuePersistentTokenOrCompleteLinkingAfterReset() throws Exception {
        externalIdentityRepository.save(
                new ExternalIdentity(alice, AuthProvider.GOOGLE, "alice-google-sub", "alice@example.com"));

        OidcUser oidcUser = buildOidcUser("alice-google-sub", "alice@example.com", "Alice", true);
        FairShareUserDetails staleOauthPrincipal = new FairShareUserDetails(alice, oidcUser);

        String resetToken = requestAndExtractToken("alice@example.com", "10.2.0.1");
        passwordResetService.resetPassword(resetToken, "BrandNewPass123");

        // 1. FairShareRememberMeServices refuses to create a persistent token for stale sessionVersion
        FairShareRememberMeServices fsRememberMe = (FairShareRememberMeServices) rememberMeServices;
        MockHttpServletRequest rmReq = new MockHttpServletRequest();
        rmReq.setParameter("remember-me", "true");
        MockHttpServletResponse rmRes = new MockHttpServletResponse();
        boolean created = fsRememberMe.issueTokenIfCurrent(
                rmReq, rmRes,
                new UsernamePasswordAuthenticationToken(staleOauthPrincipal, null, staleOauthPrincipal.getAuthorities()));
        assertThat(created).isFalse();
        assertThat(persistentLoginRepository.count()).isZero();
        Cookie clearedRm = rmRes.getCookie("remember-me");
        assertThat(clearedRm).isNotNull();
        assertThat(clearedRm.getMaxAge()).isZero();

        // 2. OAuth2AuthenticationSuccessHandler rejects stale Google login (remember-me requested) without issuing token or email
        emailService.sentMessages.clear();
        MockHttpSession oauthSession = new MockHttpSession();
        oauthSession.setAttribute(FairShareOidcUserService.SESSION_GOOGLE_REMEMBER_ME, Boolean.TRUE);
        MockHttpServletRequest oauthReq = new MockHttpServletRequest();
        oauthReq.setSession(oauthSession);
        MockHttpServletResponse oauthRes = new MockHttpServletResponse();
        OAuth2AuthenticationToken oauthAuth = new OAuth2AuthenticationToken(
                staleOauthPrincipal, staleOauthPrincipal.getAuthorities(), "google");

        oauth2SuccessHandler.onAuthenticationSuccess(oauthReq, oauthRes, oauthAuth);

        assertThat(oauthRes.getRedirectedUrl()).isEqualTo("/login?expired");
        assertThat(oauthSession.isInvalid()).isTrue();
        assertThat(persistentLoginRepository.count()).isZero();
        assertThat(emailService.sentMessages).isEmpty();

        // 3. OAuth2AuthenticationSuccessHandler rejects stale linkCompleted callback too
        MockHttpSession linkDoneSession = new MockHttpSession();
        linkDoneSession.setAttribute(FairShareOidcUserService.SESSION_GOOGLE_LINK_COMPLETED, Boolean.TRUE);
        MockHttpServletRequest linkDoneReq = new MockHttpServletRequest();
        linkDoneReq.setSession(linkDoneSession);
        MockHttpServletResponse linkDoneRes = new MockHttpServletResponse();
        oauth2SuccessHandler.onAuthenticationSuccess(linkDoneReq, linkDoneRes, oauthAuth);
        assertThat(linkDoneRes.getRedirectedUrl()).isEqualTo("/login?expired");
        assertThat(linkDoneSession.isInvalid()).isTrue();

        // 4. FairShareOidcUserService rejects Google account linking if current auth sessionVersion is stale
        User bob = userRepository.save(new User("Bob", "bob@example.com", passwordEncoder.encode("BobPass123")));
        FairShareUserDetails staleBob = new FairShareUserDetails(bob);
        String bobToken = requestAndExtractToken("bob@example.com", "10.2.0.2");
        passwordResetService.resetPassword(bobToken, "BobNewPass456");

        MockHttpSession bobLinkSession = new MockHttpSession();
        bobLinkSession.setAttribute(FairShareOidcUserService.SESSION_GOOGLE_LINK_USER_ID, bob.getId());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(staleBob, null, staleBob.getAuthorities()));
        MockHttpServletRequest bobLinkReq = new MockHttpServletRequest();
        bobLinkReq.setSession(bobLinkSession);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(bobLinkReq));
        try {
            OidcUser bobOidc = buildOidcUser("bob-google-sub", "bob@example.com", "Bob", true);
            assertThatThrownBy(() -> fairShareOidcUserService.processOidcUser(bobOidc))
                    .isInstanceOf(OAuth2AuthenticationException.class)
                    .satisfies(ex -> assertThat(((OAuth2AuthenticationException) ex).getError().getErrorCode())
                            .isEqualTo("link_session_invalid"));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
        assertThat(externalIdentityRepository.findByProviderAndProviderSubject(AuthProvider.GOOGLE, "bob-google-sub"))
                .isEmpty();

        // 5. Fresh remember-me token creation succeeds for current sessionVersion=1
        User reloadedAlice = userRepository.findById(alice.getId()).orElseThrow();
        FairShareUserDetails freshAlice = new FairShareUserDetails(reloadedAlice);
        MockHttpServletResponse okRes = new MockHttpServletResponse();
        boolean okCreated = fsRememberMe.issueTokenIfCurrent(
                rmReq, okRes,
                new UsernamePasswordAuthenticationToken(freshAlice, null, freshAlice.getAuthorities()));
        assertThat(okCreated).isTrue();
        assertThat(persistentLoginRepository.count()).isEqualTo(1);
        assertThat(okRes.getCookie("remember-me")).isNotNull();
    }

    @Test
    void concurrentRememberMeRotationAllowsExactlyOneWinnerAndCommitsTheftRevocation() throws Exception {
        persistentLoginRepository.save(new PersistentLogin("rot-series", "alice@example.com", "initial-token", Instant.now()));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger theftErrors = new AtomicInteger();

        try {
            List<Future<?>> futures = List.of(
                    pool.submit(() -> runRotationAttempt("rot-series", "initial-token", "next-A", ready, start, successes, theftErrors)),
                    pool.submit(() -> runRotationAttempt("rot-series", "initial-token", "next-B", ready, start, successes, theftErrors))
            );
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(successes.get()).isEqualTo(1);
        assertThat(theftErrors.get()).isEqualTo(1);
        // Theft detection deletion committed despite CookieTheftException being thrown
        assertThat(persistentLoginRepository.count()).isZero();
    }

    @Test
    void concurrentResetAndPersistentTokenCreationNeverLeavesUsableStaleToken() throws Exception {
        FairShareUserDetails stalePrincipal = new FairShareUserDetails(alice);
        String resetToken = requestAndExtractToken("alice@example.com", "10.3.0.1");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<Boolean> createFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                PersistentRememberMeToken newToken = new PersistentRememberMeToken(
                        alice.getEmail(), "race-create-series", "race-create-val", new Date());
                return jpaPersistentTokenRepository.createNewTokenIfSessionVersionMatches(
                        newToken, alice.getId(), stalePrincipal.getSessionVersion());
            });
            Future<Void> resetFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                passwordResetService.resetPassword(resetToken, "ResetWinsPass123");
                return null;
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            createFuture.get(10, TimeUnit.SECONDS);
            resetFuture.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        // Regardless of interleaving order, no stale persistent login row survives after reset completes
        assertThat(persistentLoginRepository.count()).isZero();
        assertThat(userRepository.findById(alice.getId()).orElseThrow().getSessionVersion()).isEqualTo(1L);
    }

    @Test
    void executorSaturationPreservesExistingActiveTokenAndRejectedDispatchRestoresPriorToken() {
        // 1. Pre-reservation with real ThreadPoolTaskExecutor (1 worker + 1 queued = 2 slots)
        ThreadPoolTaskExecutor smallExecutor = new ThreadPoolTaskExecutor();
        smallExecutor.setCorePoolSize(1);
        smallExecutor.setMaxPoolSize(1);
        smallExecutor.setQueueCapacity(1);
        smallExecutor.setThreadNamePrefix("test-pwd-mail-");
        smallExecutor.initialize();

        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        emailService.onSendHook = () -> {
            workerEntered.countDown();
            try {
                releaseWorker.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        };

        PasswordResetProperties props = new PasswordResetProperties();
        props.setAppBaseUrl("https://fairshare.test");
        props.setRequireHttps(true);
        PasswordResetService boundedService = new PasswordResetService(
                userRepository, tokenRepository, persistentLoginRepository, passwordEncoder,
                sessionRegistry, emailService, smallExecutor, resetRateLimiter, props, transactionTemplate);

        try {
            // Slot 1: occupies worker thread (T1)
            transactionTemplate.execute(s -> boundedService.requestPasswordReset("alice@example.com", "10.4.0.1"));
            assertThat(awaitLatch(workerEntered)).isTrue();

            // Slot 2: fills queue (T2 supersedes T1)
            transactionTemplate.execute(s -> boundedService.requestPasswordReset("alice@example.com", "10.4.0.2"));
            PasswordResetToken t2 = findSingleActiveToken(alice.getId());

            // Slot 3: executor saturated -> returns ACCEPTED WITHOUT invalidating T2 or inserting T3
            PasswordResetRequestResult satResult = transactionTemplate.execute(
                    s -> boundedService.requestPasswordReset("alice@example.com", "10.4.0.3"));
            assertThat(satResult).isEqualTo(PasswordResetRequestResult.accepted());
            assertThat(tokenRepository.findByUserId(alice.getId())).hasSize(2);
            assertThat(findSingleActiveToken(alice.getId()).getId()).isEqualTo(t2.getId());

            releaseWorker.countDown();
            await().atMost(Duration.ofSeconds(3)).until(() -> !emailService.sentMessages.isEmpty());
            smallExecutor.shutdown();
        } finally {
            releaseWorker.countDown();
            smallExecutor.shutdown();
        }

        // 2. Fallback recovery when a custom/racing executor throws RejectedExecutionException after commit
        emailService.resetState();
        resetRateLimiter.reset();
        tokenRepository.deleteAll();

        String deliveredT1 = requestAndExtractToken("alice@example.com", "10.5.0.1");
        PasswordResetToken storedT1 = tokenRepository
                .findByTokenHash(PasswordResetService.sha256Hex(deliveredT1)).orElseThrow();

        PasswordResetService rejectingService = new PasswordResetService(
                userRepository, tokenRepository, persistentLoginRepository, passwordEncoder,
                sessionRegistry, emailService,
                cmd -> {
                    throw new RejectedExecutionException("Simulated rejection");
                },
                resetRateLimiter, props, transactionTemplate);

        PasswordResetRequestResult rejectedResult = transactionTemplate.execute(
                s -> rejectingService.requestPasswordReset("alice@example.com", "10.5.0.2"));
        assertThat(rejectedResult).isEqualTo(PasswordResetRequestResult.accepted());

        // Unemailed T2 was deleted and previously delivered T1 was restored
        assertThat(tokenRepository.findByUserId(alice.getId())).hasSize(1);
        assertThat(tokenRepository.findById(storedT1.getId()).orElseThrow().getInvalidatedAt()).isNull();
        assertThat(passwordResetService.isTokenValid(deliveredT1)).isTrue();
    }

    @Test
    void brevoSanitizesMessageIdAndRejectsInsecureEndpointOverridesInProduction() {
        EmailProperties properties = new EmailProperties();
        properties.setEnabled(true);
        properties.setBrevoApiKey("dummy-test-key");
        properties.setFromAddress("noreply@fairshare.test");
        properties.setFromName("FairShare");
        properties.setBrevoBaseUrl("https://api.brevo.com");

        RestClient.Builder builder = RestClient.builder().baseUrl(properties.getBrevoBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        BrevoEmailService brevo = new BrevoEmailService(properties, builder.build());

        server.expect(once(), requestTo("https://api.brevo.com/v3/smtp/email"))
                .andRespond(withSuccess(
                        "{\"messageId\":\"<ok-1@brevo.test>\\r\\nFORGED LOG LINE\"}",
                        MediaType.APPLICATION_JSON));

        EmailSendResult result = brevo.send(new EmailMessage(
                "alice@example.com", "Alice", "Sub", "<p>Hi</p>", "Hi"));
        server.verify();
        assertThat(result.messageId()).isEqualTo("<ok-1@brevo.test>FORGEDLOGLINE");
        assertThat(result.messageId()).doesNotContain("\r").doesNotContain("\n").doesNotContain(" ");

        // Reject insecure HTTP or malformed Brevo endpoint overrides when require-https-base-url=true
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(EmailConfig.class);

        runner.withPropertyValues(
                        "fairshare.email.require-https-base-url=true",
                        "fairshare.email.brevo-base-url=http://api.brevo.com")
                .run(ctx -> assertThat(ctx).hasFailed());

        runner.withPropertyValues(
                        "fairshare.email.require-https-base-url=true",
                        "fairshare.email.brevo-base-url=https://user:pass@api.brevo.com")
                .run(ctx -> assertThat(ctx).hasFailed());

        runner.withPropertyValues(
                        "fairshare.email.require-https-base-url=true",
                        "fairshare.email.brevo-base-url=https://api.brevo.com?leak=1")
                .run(ctx -> assertThat(ctx).hasFailed());

        runner.withPropertyValues(
                        "fairshare.email.require-https-base-url=true",
                        "fairshare.email.brevo-base-url=https://api.brevo.com")
                .run(ctx -> assertThat(ctx).hasNotFailed());
    }

    private void runRotationAttempt(
            String series,
            String oldToken,
            String newToken,
            CountDownLatch ready,
            CountDownLatch start,
            AtomicInteger successes,
            AtomicInteger theftErrors) {
        ready.countDown();
        try {
            start.await(5, TimeUnit.SECONDS);
            jpaPersistentTokenRepository.rotateToken(series, oldToken, newToken, 30 * 24 * 60 * 60);
            successes.incrementAndGet();
        } catch (CookieTheftException ex) {
            theftErrors.incrementAndGet();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private int invokeFilter(AuthRateLimitFilter filter, String method, String uri, String ip) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        req.setRemoteAddr(ip);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res.getStatus();
    }

    private PasswordResetToken findSingleActiveToken(Long userId) {
        List<PasswordResetToken> active = tokenRepository.findByUserId(userId).stream()
                .filter(t -> t.getUsedAt() == null && t.getInvalidatedAt() == null)
                .toList();
        assertThat(active).hasSize(1);
        return active.get(0);
    }

    private String requestAndExtractToken(String email, String ip) {
        int before = emailService.sentMessages.size();
        PasswordResetRequestResult result = passwordResetService.requestPasswordReset(email, ip);
        assertThat(result.status()).isEqualTo(PasswordResetRequestResult.Status.ACCEPTED);
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() > before);
        Matcher matcher = TOKEN_PATTERN.matcher(emailService.sentMessages.get(emailService.sentMessages.size() - 1).textContent());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private static boolean awaitLatch(CountDownLatch latch) {
        try {
            return latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static OidcUser buildOidcUser(String sub, String email, String name, boolean emailVerified) {
        OidcIdToken idToken = new OidcIdToken(
                "mock-id-token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of(
                        "sub", sub,
                        "email", email,
                        "email_verified", emailVerified,
                        "name", name,
                        "iss", "https://accounts.google.com",
                        "aud", List.of("test-google-client-id")
                ));
        return new DefaultOidcUser(List.of(), idToken, "sub");
    }
}
