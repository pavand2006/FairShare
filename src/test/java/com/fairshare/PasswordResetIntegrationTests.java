package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fairshare.config.PasswordResetProperties;
import com.fairshare.model.AuthProvider;
import com.fairshare.model.ExternalIdentity;
import com.fairshare.model.GroupCategory;
import com.fairshare.model.PasswordResetToken;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExternalIdentityRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.PasswordResetTokenRepository;
import com.fairshare.repository.PersistentLoginRepository;
import com.fairshare.repository.UserRepository;
import com.fairshare.security.AuthRateLimitFilter;
import com.fairshare.security.PasswordResetRateLimiter;
import com.fairshare.service.EmailMessage;
import com.fairshare.service.EmailSendResult;
import com.fairshare.service.EmailService;
import com.fairshare.service.GroupService;
import com.fairshare.service.InvalidPasswordException;
import com.fairshare.service.InvalidPasswordResetTokenException;
import com.fairshare.service.PasswordResetRequestResult;
import com.fairshare.service.PasswordResetService;
import com.fairshare.dto.CreateGroupRequest;
import jakarta.servlet.http.Cookie;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:fairshare_pwd_reset_test;DB_CLOSE_DELAY=-1",
        "APP_BASE_URL=https://fairshare.test"
})
class PasswordResetIntegrationTests {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("https://fairshare\\.test/reset-password\\?token=([A-Za-z0-9_-]+)");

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
    private GroupMemberRepository groupMemberRepository;

    @Autowired
    private ExpenseGroupRepository expenseGroupRepository;

    @Autowired
    private GroupService groupService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PasswordResetRateLimiter rateLimiter;

    @Autowired
    private AuthRateLimitFilter authRateLimitFilter;

    @Autowired
    private SessionRegistry sessionRegistry;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private RecordingEmailService emailService;

    private User alice;
    private User bob;
    private User googleOnly;

    @TestConfiguration
    static class RecordingEmailConfig {
        @Bean
        @Primary
        RecordingEmailService resetRecordingEmailService() {
            return new RecordingEmailService();
        }
    }

    static class RecordingEmailService implements EmailService {
        final List<EmailMessage> sentMessages = new CopyOnWriteArrayList<>();
        final AtomicBoolean enabled = new AtomicBoolean(true);
        final AtomicBoolean throwOnSend = new AtomicBoolean(false);

        void resetState() {
            sentMessages.clear();
            enabled.set(true);
            throwOnSend.set(false);
        }

        @Override
        public EmailSendResult send(EmailMessage message) {
            if (throwOnSend.get()) {
                throw new RuntimeException("Simulated email outage");
            }
            sentMessages.add(message);
            return EmailSendResult.sent("<reset-msg@brevo.test>");
        }

        @Override
        public boolean isEnabled() {
            return enabled.get();
        }
    }

    @BeforeEach
    void setUp() {
        emailService.resetState();
        rateLimiter.reset();
        authRateLimitFilter.reset();
        tokenRepository.deleteAll();
        persistentLoginRepository.deleteAll();
        externalIdentityRepository.deleteAll();
        groupMemberRepository.deleteAll();
        expenseGroupRepository.deleteAll();
        userRepository.deleteAll();

        alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("OldPassword123")));
        bob = userRepository.save(new User("Bob", "bob@example.com", passwordEncoder.encode("BobPassword123")));
        googleOnly = userRepository.save(new User("Gina", "gina@example.com", null));
        externalIdentityRepository.save(new ExternalIdentity(googleOnly, AuthProvider.GOOGLE, "google-only-sub", "gina@example.com"));
    }

    @Test
    void requestStoresOnlySha256HashUsesTrustedAppBaseUrlAndReplacesPreviousToken() {
        PasswordResetRequestResult firstResult = passwordResetService.requestPasswordReset("Alice@Example.com", "10.0.0.1");
        assertThat(firstResult.status()).isEqualTo(PasswordResetRequestResult.Status.ACCEPTED);
        assertThat(firstResult.message()).isEqualTo(PasswordResetRequestResult.GENERIC_ACCEPTED_MESSAGE);

        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() == 1);
        String firstToken = extractToken(emailService.sentMessages.get(0));
        assertThat(firstToken).hasSize(43);

        PasswordResetToken firstStored = tokenRepository.findByUserId(alice.getId()).get(0);
        assertThat(firstStored.getTokenHash()).hasSize(64);
        assertThat(firstStored.getTokenHash()).isEqualTo(PasswordResetService.sha256Hex(firstToken));
        assertThat(firstStored.getTokenHash()).isNotEqualTo(firstToken);
        assertThat(Duration.between(firstStored.getCreatedAt(), firstStored.getExpiresAt()))
                .isEqualTo(Duration.ofMinutes(15));

        // Second request invalidates the first token
        passwordResetService.requestPasswordReset("alice@example.com", "10.0.0.1");
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() == 2);
        String secondToken = extractToken(emailService.sentMessages.get(1));

        assertThat(passwordResetService.isTokenValid(firstToken)).isFalse();
        assertThat(passwordResetService.isTokenValid(secondToken)).isTrue();
        assertThatThrownBy(() -> passwordResetService.resetPassword(firstToken, "NewPassword123"))
                .isInstanceOf(InvalidPasswordResetTokenException.class);
    }

    @Test
    void expiredAndReusedTokensAreRejectedAndInvalidPasswordDoesNotConsumeToken() throws Exception {
        passwordResetService.requestPasswordReset("alice@example.com", "10.0.0.2");
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() == 1);
        String rawToken = extractToken(emailService.sentMessages.get(0));

        // Short password fails validation without consuming token
        assertThatThrownBy(() -> passwordResetService.resetPassword(rawToken, "short"))
                .isInstanceOf(InvalidPasswordException.class);
        assertThat(passwordResetService.isTokenValid(rawToken)).isTrue();

        // Backdate expiry past 15 minutes directly in DB (expires_at is intentionally updatable=false on entity)
        PasswordResetToken token = tokenRepository.findByTokenHash(PasswordResetService.sha256Hex(rawToken)).orElseThrow();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE password_reset_tokens SET expires_at = ? WHERE id = ?")) {
            ps.setTimestamp(1, Timestamp.from(Instant.now().minusSeconds(60)));
            ps.setLong(2, token.getId());
            ps.executeUpdate();
        }

        assertThat(passwordResetService.isTokenValid(rawToken)).isFalse();
        assertThatThrownBy(() -> passwordResetService.resetPassword(rawToken, "ValidNewPass123"))
                .isInstanceOf(InvalidPasswordResetTokenException.class);

        // Fresh token can only be consumed once
        passwordResetService.requestPasswordReset("alice@example.com", "10.0.0.2");
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() == 2);
        String freshToken = extractToken(emailService.sentMessages.get(1));

        passwordResetService.resetPassword(freshToken, "ValidNewPass123");
        assertThat(passwordResetService.isTokenValid(freshToken)).isFalse();
        assertThatThrownBy(() -> passwordResetService.resetPassword(freshToken, "AnotherPass123"))
                .isInstanceOf(InvalidPasswordResetTokenException.class);
    }

    @Test
    void concurrentTokenConsumptionAllowsExactlyOneWinner() throws Exception {
        passwordResetService.requestPasswordReset("alice@example.com", "10.0.0.3");
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() == 1);
        String rawToken = extractToken(emailService.sentMessages.get(0));

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger tokenRejections = new AtomicInteger(0);
        List<String> winningPasswords = new CopyOnWriteArrayList<>();

        try {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String candidate = "ConcurrentPass" + i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        passwordResetService.resetPassword(rawToken, candidate);
                        successes.incrementAndGet();
                        winningPasswords.add(candidate);
                    } catch (InvalidPasswordResetTokenException ex) {
                        tokenRejections.incrementAndGet();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(successes.get()).isEqualTo(1);
        assertThat(tokenRejections.get()).isEqualTo(threads - 1);

        User updated = userRepository.findById(alice.getId()).orElseThrow();
        assertThat(passwordEncoder.matches(winningPasswords.get(0), updated.getPasswordHash())).isTrue();
    }

    @Test
    void unknownAndGoogleOnlyAccountsReturnGenericResponseWithoutTokensOrEmails() throws Exception {
        PasswordResetRequestResult unknown = passwordResetService.requestPasswordReset("nobody@example.com", "10.0.0.4");
        PasswordResetRequestResult google = passwordResetService.requestPasswordReset("gina@example.com", "10.0.0.5");

        assertThat(unknown).isEqualTo(PasswordResetRequestResult.accepted());
        assertThat(google).isEqualTo(PasswordResetRequestResult.accepted());

        Thread.sleep(200);
        assertThat(tokenRepository.count()).isZero();
        assertThat(emailService.sentMessages).isEmpty();
        assertThat(userRepository.findById(googleOnly.getId()).orElseThrow().getPasswordHash()).isNull();
    }

    @Test
    void rateLimitingEnforcesAccountAndIpLimitsIdenticallyForUnknownEmails() {
        for (int i = 0; i < 5; i++) {
            assertThat(passwordResetService.requestPasswordReset("unknown@example.com", "10.0.1." + i).status())
                    .isEqualTo(PasswordResetRequestResult.Status.ACCEPTED);
        }
        assertThat(passwordResetService.requestPasswordReset("unknown@example.com", "10.0.1.99").status())
                .isEqualTo(PasswordResetRequestResult.Status.RATE_LIMITED);

        // IP limit across distinct emails
        for (int i = 0; i < 10; i++) {
            assertThat(passwordResetService.requestPasswordReset("u" + i + "@example.com", "192.0.2.50").status())
                    .isEqualTo(PasswordResetRequestResult.Status.ACCEPTED);
        }
        assertThat(passwordResetService.requestPasswordReset("u99@example.com", "192.0.2.50").status())
                .isEqualTo(PasswordResetRequestResult.Status.RATE_LIMITED);
    }

    @Test
    void resetRevokesAllSessionsAndRememberMeTokensWhilePreservingGoogleLinkAndGroupsAndOtherUsers() throws Exception {
        // Link Google to Alice and create a group to verify preservation
        externalIdentityRepository.save(new ExternalIdentity(alice, AuthProvider.GOOGLE, "alice-google-sub", "alice@example.com"));
        CreateGroupRequest groupReq = new CreateGroupRequest();
        groupReq.setName("Reset Safe Group");
        groupReq.setCategory(GroupCategory.FRIENDS);
        Long groupId = groupService.createGroup(alice.getId(), groupReq).getId();

        // Alice logs in across two sessions (session2 with remember-me)
        MvcResult login1 = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "OldPassword123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andReturn();
        MockHttpSession aliceSession1 = (MockHttpSession) login1.getRequest().getSession(false);

        MvcResult login2 = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "OldPassword123")
                        .param("remember-me", "on"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andReturn();
        MockHttpSession aliceSession2 = (MockHttpSession) login2.getRequest().getSession(false);
        Cookie rememberCookie = login2.getResponse().getCookie("remember-me");
        assertThat(rememberCookie).isNotNull();

        // Session 3 created via remember-me auto-login restoration
        MvcResult login3 = mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", rememberCookie.getValue())))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession aliceSession3 = (MockHttpSession) login3.getRequest().getSession(false);

        // Bob has his own active session which must remain valid
        MvcResult bobLogin = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "bob@example.com")
                        .param("password", "BobPassword123"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        MockHttpSession bobSession = (MockHttpSession) bobLogin.getRequest().getSession(false);

        // Perform Alice's password reset (filter strictly by reset subject because logins emit login notifications)
        emailService.sentMessages.clear();
        passwordResetService.requestPasswordReset("alice@example.com", "10.0.0.9");
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.stream()
                .anyMatch(m -> PasswordResetService.EMAIL_SUBJECT.equals(m.subject())));
        EmailMessage resetMsg = emailService.sentMessages.stream()
                .filter(m -> PasswordResetService.EMAIL_SUBJECT.equals(m.subject()))
                .findFirst()
                .orElseThrow();
        String rawToken = extractToken(resetMsg);
        passwordResetService.resetPassword(rawToken, "BrandNewPass123");

        // All remember-me tokens deleted from DB
        assertThat(persistentLoginRepository.count()).isZero();

        // All 3 of Alice's active sessions are expired and rejected on next request
        mockMvc.perform(get("/dashboard").session(aliceSession1))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?expired"));
        mockMvc.perform(get("/dashboard").session(aliceSession2))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?expired"));
        mockMvc.perform(get("/dashboard").session(aliceSession3))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?expired"));

        // Alice's old remember-me cookie can no longer restore auth
        mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", rememberCookie.getValue())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        // Bob's session remains completely unaffected
        mockMvc.perform(get("/dashboard").session(bobSession))
                .andExpect(status().isOk());

        // Old password fails; new password succeeds
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "OldPassword123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "BrandNewPass123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"));

        // Google identity and group remain intact
        assertThat(externalIdentityRepository.findByProviderAndProviderSubject(AuthProvider.GOOGLE, "alice-google-sub"))
                .isPresent();
        assertThat(expenseGroupRepository.findById(groupId)).isPresent();
    }

    @Test
    void disabledEmailDeliveryFailureAndSaturatedExecutorReturnGenericAcceptedResponse() throws Exception {
        // 1. Disabled email
        emailService.enabled.set(false);
        assertThat(passwordResetService.requestPasswordReset("alice@example.com", "10.0.2.1"))
                .isEqualTo(PasswordResetRequestResult.accepted());
        Thread.sleep(150);
        assertThat(emailService.sentMessages).isEmpty();

        // 2. Delivery exception
        emailService.resetState();
        emailService.throwOnSend.set(true);
        assertThat(passwordResetService.requestPasswordReset("alice@example.com", "10.0.2.2"))
                .isEqualTo(PasswordResetRequestResult.accepted());
        Thread.sleep(150);

        // 3. Saturated executor
        PasswordResetProperties props = new PasswordResetProperties();
        props.setAppBaseUrl("https://fairshare.test");
        props.setRequireHttps(true);
        PasswordResetService saturatedService = new PasswordResetService(
                userRepository,
                tokenRepository,
                persistentLoginRepository,
                passwordEncoder,
                sessionRegistry,
                emailService,
                cmd -> {
                    throw new RejectedExecutionException("Queue full");
                },
                rateLimiter,
                props);
        emailService.resetState();
        assertThatCode(() -> transactionTemplate.execute(status -> {
            PasswordResetRequestResult result = saturatedService.requestPasswordReset("alice@example.com", "10.0.2.3");
            assertThat(result).isEqualTo(PasswordResetRequestResult.accepted());
            return null;
        })).doesNotThrowAnyException();
    }

    @Test
    void appBaseUrlRequiresHttpsInProductionAndRejectsInvalidUrls() {
        assertThat(PasswordResetProperties.validateAndNormalizeBaseUrl("https://fairshare.example.com/", true))
                .isEqualTo("https://fairshare.example.com");

        assertThatThrownBy(() -> PasswordResetProperties.validateAndNormalizeBaseUrl("http://fairshare.example.com", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HTTPS");

        assertThatThrownBy(() -> PasswordResetProperties.validateAndNormalizeBaseUrl("https://fairshare.example.com?foo=bar", true))
                .isInstanceOf(IllegalStateException.class);
    }

    private String extractToken(EmailMessage message) {
        Matcher matcher = TOKEN_PATTERN.matcher(message.textContent());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
