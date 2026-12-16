package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.fairshare.dto.CreateGroupRequest;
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
import com.fairshare.service.PasswordResetRequestResult;
import com.fairshare.service.PasswordResetService;
import jakarta.servlet.http.Cookie;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:fairshare_pwd_reset_web_test;DB_CLOSE_DELAY=-1",
        "APP_BASE_URL=https://fairshare.test",
        "fairshare.password-reset.cleanup.enabled=false"
})
class PasswordResetWebIntegrationTests {

    private static final Pattern TOKEN_PATTERN =
            Pattern.compile("https://fairshare\\.test/reset-password\\?token=([A-Za-z0-9_-]+)");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ExternalIdentityRepository externalIdentityRepository;

    @Autowired
    private PasswordResetTokenRepository tokenRepository;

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
    private PasswordResetService passwordResetService;

    @Autowired
    private PasswordResetRateLimiter rateLimiter;

    @Autowired
    private AuthRateLimitFilter authRateLimitFilter;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private WebTestEmailService emailService;

    private User alice;
    private User googleOnly;

    @TestConfiguration
    static class WebTestEmailConfig {
        @Bean
        @Primary
        WebTestEmailService webTestEmailService() {
            return new WebTestEmailService();
        }
    }

    static class WebTestEmailService implements EmailService {
        final List<EmailMessage> sentMessages = new CopyOnWriteArrayList<>();

        @Override
        public EmailSendResult send(EmailMessage message) {
            sentMessages.add(message);
            return EmailSendResult.sent("<web-msg@brevo.test>");
        }

        @Override
        public boolean isEnabled() {
            return true;
        }
    }

    @BeforeEach
    void setUp() {
        emailService.sentMessages.clear();
        rateLimiter.reset();
        authRateLimitFilter.reset();
        tokenRepository.deleteAll();
        persistentLoginRepository.deleteAll();
        externalIdentityRepository.deleteAll();
        groupMemberRepository.deleteAll();
        expenseGroupRepository.deleteAll();
        userRepository.deleteAll();

        alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("OldPassword123")));
        googleOnly = userRepository.save(new User("Gina", "gina@example.com", null));
        externalIdentityRepository.save(
                new ExternalIdentity(googleOnly, AuthProvider.GOOGLE, "gina-sub-web", "gina@example.com"));
    }

    @Test
    void loginPageShowsForgotPasswordLinkAndRecoveryAlerts() throws Exception {
        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Forgot password?")))
                .andExpect(content().string(containsString("/forgot-password")));

        mockMvc.perform(get("/login").param("reset", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Your password has been reset.")));

        mockMvc.perform(get("/login").param("rememberMeInvalid", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("saved sign-in session was invalidated")));
    }

    @Test
    void publicRecoveryRoutesEnforceHeadersCsrfAndGenericPrgConfirmation() throws Exception {
        // GET /forgot-password is public and sets strict recovery headers
        mockMvc.perform(get("/forgot-password"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(containsString("Forgot your password?")))
                .andExpect(content().string(not(containsString("https://"))));

        // POST /forgot-password requires CSRF and retains strict headers on 403
        mockMvc.perform(post("/forgot-password").param("email", "alice@example.com"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));

        // Invalid / oversize email shows field validation errors without calling service
        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", "not-an-email"))
                .andExpect(status().isOk())
                .andExpect(view().name("forgot-password"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(model().attributeHasFieldErrors("forgotPasswordRequest", "email"));

        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", "a".repeat(250) + "@example.com"))
                .andExpect(status().isOk())
                .andExpect(view().name("forgot-password"))
                .andExpect(model().attributeHasFieldErrors("forgotPasswordRequest", "email"));

        // Eligible, unknown, and Google-only accounts all redirect identically via PRG
        for (String candidateEmail : List.of("alice@example.com", "nobody@example.com", "gina@example.com")) {
            MvcResult res = mockMvc.perform(post("/forgot-password")
                            .with(csrf())
                            .param("email", candidateEmail)
                            .with(req -> {
                                req.setRemoteAddr("10.10.1." + candidateEmail.length());
                                return req;
                            }))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/forgot-password/sent"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"))
                    .andReturn();
            assertThat(res.getFlashMap().isEmpty()).isTrue();
        }

        mockMvc.perform(get("/forgot-password/sent"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(containsString(PasswordResetRequestResult.GENERIC_ACCEPTED_MESSAGE)));

        // Only Alice receives an email; Gina stays passwordless
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() == 1);
        assertThat(emailService.sentMessages.get(0).toEmail()).isEqualTo("alice@example.com");
        assertThat(userRepository.findById(googleOnly.getId()).orElseThrow().getPasswordHash()).isNull();
    }

    @Test
    void getResetPasswordNeverConsumesTokenAndHandlesInvalidExpiredAndSupersededLinks() throws Exception {
        String token1 = requestTokenViaWeb("alice@example.com", "10.20.0.1");

        // Repeated GETs do NOT consume the token; page contains password toggles and no external links
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(get("/reset-password").param("token", token1))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"))
                    .andExpect(content().string(containsString("Choose a new password")))
                    .andExpect(content().string(containsString("data-password-toggle=\"newPassword\"")))
                    .andExpect(content().string(containsString("data-password-toggle=\"confirmPassword\"")))
                    .andExpect(content().string(not(containsString("https://"))));
        }
        assertThat(passwordResetService.isTokenValid(token1)).isTrue();

        // Missing or bogus token renders friendly unavailable message
        mockMvc.perform(get("/reset-password"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(containsString("Reset link unavailable")))
                .andExpect(content().string(containsString("/forgot-password")));

        // Superseding token1 with token2 makes token1 unavailable
        String token2 = requestTokenViaWeb("alice@example.com", "10.20.0.2");
        mockMvc.perform(get("/reset-password").param("token", token1))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Reset link unavailable")));

        // Backdating token2 makes token2 unavailable
        PasswordResetToken stored2 = tokenRepository.findByTokenHash(PasswordResetService.sha256Hex(token2)).orElseThrow();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE password_reset_tokens SET expires_at = ? WHERE id = ?")) {
            ps.setTimestamp(1, Timestamp.from(Instant.now().minusSeconds(60)));
            ps.setLong(2, stored2.getId());
            ps.executeUpdate();
        }
        mockMvc.perform(get("/reset-password").param("token", token2))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Reset link unavailable")));
    }

    @Test
    void postResetPasswordEnforcesCsrfValidationMatchAndRevokesOldSessionsWithoutAutoLogin() throws Exception {
        CreateGroupRequest groupReq = new CreateGroupRequest();
        groupReq.setName("Web Reset Group");
        groupReq.setCategory(GroupCategory.HOME);
        Long groupId = groupService.createGroup(alice.getId(), groupReq).getId();

        // Alice logs in with remember-me before resetting
        MvcResult loginBefore = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "OldPassword123")
                        .param("remember-me", "on"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andReturn();
        MockHttpSession oldSession = (MockHttpSession) loginBefore.getRequest().getSession(false);
        Cookie oldRememberCookie = loginBefore.getResponse().getCookie("remember-me");
        assertThat(oldRememberCookie).isNotNull();

        String rawToken = requestTokenViaWeb("alice@example.com", "10.30.0.1");

        // Missing CSRF is rejected with strict headers
        mockMvc.perform(post("/reset-password")
                        .param("token", rawToken)
                        .param("newPassword", "NewStrongPass123")
                        .param("confirmPassword", "NewStrongPass123"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));

        // Mismatched passwords do not consume token
        mockMvc.perform(post("/reset-password")
                        .with(csrf())
                        .param("token", rawToken)
                        .param("newPassword", "NewStrongPass123")
                        .param("confirmPassword", "DifferentPass123"))
                .andExpect(status().isOk())
                .andExpect(view().name("reset-password"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(model().attributeHasFieldErrors("resetPasswordRequest", "confirmPassword"));
        assertThat(passwordResetService.isTokenValid(rawToken)).isTrue();

        // Overlong multi-byte password (>72 UTF-8 bytes) does not consume token
        mockMvc.perform(post("/reset-password")
                        .with(csrf())
                        .param("token", rawToken)
                        .param("newPassword", "\u00e9".repeat(37))
                        .param("confirmPassword", "\u00e9".repeat(37)))
                .andExpect(status().isOk())
                .andExpect(view().name("reset-password"))
                .andExpect(model().attributeHasFieldErrors("resetPasswordRequest", "newPassword"));
        assertThat(passwordResetService.isTokenValid(rawToken)).isTrue();

        // Valid reset redirects to /login?reset without auto-authenticating
        MvcResult resetResult = mockMvc.perform(post("/reset-password")
                        .with(csrf())
                        .param("token", rawToken)
                        .param("newPassword", "NewStrongPass123")
                        .param("confirmPassword", "NewStrongPass123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?reset"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andReturn();
        assertThat(resetResult.getRequest().getSession(false)).isNull();

        // Reusing consumed token renders unavailable message
        mockMvc.perform(get("/reset-password").param("token", rawToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Reset link unavailable")));
        mockMvc.perform(post("/reset-password")
                        .with(csrf())
                        .param("token", rawToken)
                        .param("newPassword", "AnotherPass123")
                        .param("confirmPassword", "AnotherPass123"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Reset link unavailable")));

        // Old session and old remember-me cookie are rejected
        mockMvc.perform(get("/dashboard").session(oldSession))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?expired"));
        mockMvc.perform(get("/dashboard").cookie(new Cookie("remember-me", oldRememberCookie.getValue())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        // Old password fails; new password succeeds and preserves groups
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "OldPassword123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "NewStrongPass123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"));
        assertThat(expenseGroupRepository.findById(groupId)).isPresent();
    }

    @Test
    void forgotAndResetEndpointsEnforceBoundedIpRateLimitsIdentically() throws Exception {
        // Forgot-password rate limit (5 account / 10 IP) returns 429 identically for unknown emails
        for (int i = 0; i < 5; i++) {
            final int ipSuffix = 10 + i;
            mockMvc.perform(post("/forgot-password")
                            .with(csrf())
                            .param("email", "unknown@example.com")
                            .with(req -> {
                                req.setRemoteAddr("198.51.100." + ipSuffix);
                                return req;
                            }))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/forgot-password/sent"));
        }
        mockMvc.perform(post("/forgot-password")
                        .with(csrf())
                        .param("email", "unknown@example.com")
                        .with(req -> {
                            req.setRemoteAddr("198.51.100.99");
                            return req;
                        }))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(containsString(PasswordResetRequestResult.RATE_LIMITED_MESSAGE)));

        // Reset-submission IP rate limit (10 per IP) returns 429 without consuming a valid token
        String validToken = requestTokenViaWeb("alice@example.com", "203.0.113.5");
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(post("/reset-password")
                            .with(csrf())
                            .param("token", "bogus-token-" + i)
                            .param("newPassword", "ValidPass123")
                            .param("confirmPassword", "ValidPass123")
                            .with(req -> {
                                req.setRemoteAddr("203.0.113.50");
                                return req;
                            }))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/reset-password")
                        .with(csrf())
                        .param("token", validToken)
                        .param("newPassword", "ValidPass123")
                        .param("confirmPassword", "ValidPass123")
                        .with(req -> {
                            req.setRemoteAddr("203.0.113.50");
                            return req;
                        }))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(containsString("Too many password reset attempts.")));
        assertThat(passwordResetService.isTokenValid(validToken)).isTrue();
    }

    private String requestTokenViaWeb(String email, String ip) throws Exception {
        int before = emailService.sentMessages.size();
        mockMvc.perform(post("/forgot-password")
                        .with(csrf())
                        .param("email", email)
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        }))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/forgot-password/sent"));

        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() > before);
        Matcher matcher = TOKEN_PATTERN.matcher(
                emailService.sentMessages.get(emailService.sentMessages.size() - 1).textContent());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
