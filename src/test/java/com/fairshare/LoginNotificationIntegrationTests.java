package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fairshare.model.User;
import com.fairshare.repository.PersistentLoginRepository;
import com.fairshare.repository.UserRepository;
import com.fairshare.security.AuthRateLimitFilter;
import com.fairshare.security.FairShareOidcUserService;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.security.OAuth2AuthenticationSuccessHandler;
import com.fairshare.service.EmailMessage;
import com.fairshare.service.EmailSendResult;
import com.fairshare.service.EmailService;
import com.fairshare.service.LoginNotificationService;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:fairshare_login_notify_test;DB_CLOSE_DELAY=-1",
        "GOOGLE_CLIENT_ID=test-google-client-id",
        "GOOGLE_CLIENT_SECRET=test-google-client-secret"
})
class LoginNotificationIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PersistentLoginRepository persistentLoginRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AuthRateLimitFilter authRateLimitFilter;

    @Autowired
    private OAuth2AuthenticationSuccessHandler oauth2SuccessHandler;

    @Autowired
    private RecordingEmailService emailService;

    private User alice;

    @TestConfiguration
    static class RecordingEmailConfig {
        @Bean
        @Primary
        RecordingEmailService recordingEmailService() {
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
                throw new RuntimeException("Simulated SMTP failure");
            }
            sentMessages.add(message);
            return EmailSendResult.sent("<msg-test@brevo.test>");
        }

        @Override
        public boolean isEnabled() {
            return enabled.get();
        }
    }

    @BeforeEach
    void setUp() {
        emailService.resetState();
        authRateLimitFilter.reset();
        persistentLoginRepository.deleteAll();
        userRepository.deleteAll();
        alice = userRepository.save(new User(
                "Alice <script>alert(1)</script>",
                "alice@example.com",
                passwordEncoder.encode("Password123")));
    }

    @Test
    void passwordLoginSendsSingleEscapedAsyncNotificationWithBrowserAndOs() throws Exception {
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .header("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                        .param("email", "alice@example.com")
                        .param("password", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"));

        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() == 1);
        Thread.sleep(100);
        assertThat(emailService.sentMessages).hasSize(1);

        EmailMessage sent = emailService.sentMessages.get(0);
        assertThat(sent.toEmail()).isEqualTo("alice@example.com");
        assertThat(sent.subject()).isEqualTo(LoginNotificationService.SUBJECT);
        assertThat(sent.htmlContent()).contains("Alice &lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(sent.htmlContent()).doesNotContain("<script>alert(1)</script>");
        assertThat(sent.htmlContent()).contains("Password");
        assertThat(sent.htmlContent()).contains("UTC");
        assertThat(sent.htmlContent()).contains("Google Chrome");
        assertThat(sent.htmlContent()).contains("macOS");
        assertThat(sent.textContent()).contains("Password").contains("Google Chrome").contains("macOS");
    }

    @Test
    void googleLoginSendsSingleNotificationWithUnknownFallbackWhenUserAgentMissing() throws Exception {
        FairShareUserDetails principal = new FairShareUserDetails(alice);
        OAuth2AuthenticationToken auth = new OAuth2AuthenticationToken(
                principal, principal.getAuthorities(), "google");

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        oauth2SuccessHandler.onAuthenticationSuccess(request, response, auth);

        assertThat(response.getRedirectedUrl()).isEqualTo("/dashboard");

        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() == 1);
        EmailMessage sent = emailService.sentMessages.get(0);
        assertThat(sent.toEmail()).isEqualTo("alice@example.com");
        assertThat(sent.htmlContent()).contains("Google");
        assertThat(sent.htmlContent()).contains("Unknown");
    }

    @Test
    void googleAccountLinkingDoesNotSendLoginNotification() throws Exception {
        FairShareUserDetails principal = new FairShareUserDetails(alice);
        OAuth2AuthenticationToken auth = new OAuth2AuthenticationToken(
                principal, principal.getAuthorities(), "google");

        MockHttpSession session = new MockHttpSession();
        session.setAttribute(FairShareOidcUserService.SESSION_GOOGLE_LINK_COMPLETED, Boolean.TRUE);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);
        MockHttpServletResponse response = new MockHttpServletResponse();

        oauth2SuccessHandler.onAuthenticationSuccess(request, response, auth);

        assertThat(response.getRedirectedUrl()).isEqualTo("/settings?linked=true");
        Thread.sleep(200);
        assertThat(emailService.sentMessages).isEmpty();
    }

    @Test
    void rememberMeRestorationFailedLoginPollingAndLogoutDoNotSendNotifications() throws Exception {
        // 1. Failed login -> no notification
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "WrongPassword"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
        Thread.sleep(150);
        assertThat(emailService.sentMessages).isEmpty();

        // 2. Explicit login with remember-me -> 1 notification
        MvcResult loginResult = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "Password123")
                        .param("remember-me", "on"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andReturn();
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() == 1);

        emailService.sentMessages.clear();

        // 3. Remember-me restoration + polling + logout -> 0 notifications
        Cookie rememberCookie = loginResult.getResponse().getCookie("remember-me");
        assertThat(rememberCookie).isNotNull();

        MvcResult restored = mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", rememberCookie.getValue())))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession restoredSession = (MockHttpSession) restored.getRequest().getSession(false);

        mockMvc.perform(get("/dashboard/live").session(restoredSession))
                .andExpect(status().isOk());

        mockMvc.perform(post("/logout").session(restoredSession).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?logout"));

        Thread.sleep(200);
        assertThat(emailService.sentMessages).isEmpty();
    }

    @Test
    void emailFailureAndDisabledModeAndSaturatedExecutorNeverBlockLogin() throws Exception {
        // 1. Delivery exception does not block login
        emailService.throwOnSend.set(true);
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"));
        Thread.sleep(150);

        // 2. Disabled email mode skips send
        emailService.resetState();
        emailService.enabled.set(false);
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"));
        Thread.sleep(150);
        assertThat(emailService.sentMessages).isEmpty();

        // 3. Saturated executor drops gracefully without throwing
        emailService.enabled.set(true);
        LoginNotificationService saturatedService = new LoginNotificationService(
                emailService,
                command -> {
                    throw new RejectedExecutionException("Queue full");
                });
        FairShareUserDetails principal = new FairShareUserDetails(alice);
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                principal, null, principal.getAuthorities());
        assertThatCode(() -> saturatedService.notifyLoginAsync(auth, "Password", new MockHttpServletRequest()))
                .doesNotThrowAnyException();
    }
}
