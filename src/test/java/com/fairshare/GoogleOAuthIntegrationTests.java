package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fairshare.config.H2SchemaCompatibilityInitializer;
import com.fairshare.model.AuthProvider;
import com.fairshare.model.ExternalIdentity;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExternalIdentityRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.PersistentLoginRepository;
import com.fairshare.repository.UserRepository;
import com.fairshare.security.AuthRateLimitFilter;
import com.fairshare.security.FairShareOidcUserService;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.security.OAuth2AuthenticationFailureHandler;
import com.fairshare.security.OAuth2AuthenticationSuccessHandler;
import jakarta.servlet.http.Cookie;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:fairshare_oauth_test;DB_CLOSE_DELAY=-1",
        "GOOGLE_CLIENT_ID=test-google-client-id",
        "GOOGLE_CLIENT_SECRET=test-google-client-secret"
})
class GoogleOAuthIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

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
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AuthRateLimitFilter authRateLimitFilter;

    @Autowired
    private FairShareOidcUserService fairShareOidcUserService;

    @Autowired
    private OAuth2AuthenticationSuccessHandler oauth2SuccessHandler;

    @Autowired
    private OAuth2AuthenticationFailureHandler oauth2FailureHandler;

    @Autowired
    private H2SchemaCompatibilityInitializer h2SchemaCompatibilityInitializer;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        authRateLimitFilter.reset();
        persistentLoginRepository.deleteAll();
        externalIdentityRepository.deleteAll();
        groupMemberRepository.deleteAll();
        expenseGroupRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void loginAndRegisterPagesShowGoogleButtonAndAllowGoogleFormActionInCspWhenConfigured() throws Exception {
        MvcResult loginPage = mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Continue with Google")))
                .andExpect(content().string(containsString("/oauth2/google")))
                .andReturn();

        String csp = loginPage.getResponse().getHeader("Content-Security-Policy");
        assertThat(csp).contains("form-action 'self' https://accounts.google.com");
        assertThat(csp).contains("default-src 'self'");
        assertThat(csp).contains("object-src 'none'");

        String loginHtml = loginPage.getResponse().getContentAsString();
        assertThat(loginHtml.split("Keep me signed in for 30 days", -1)).hasSize(2);
        assertThat(loginHtml).contains("id=\"remember-me\" name=\"remember-me\" type=\"checkbox\">");
        assertThat(loginHtml).contains("id=\"google-remember-me-hidden\" name=\"rememberMe\" value=\"false\"");
        assertThat(loginHtml).doesNotContain("id=\"google-remember-me\"");

        MvcResult registerPage = mockMvc.perform(get("/register"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Continue with Google")))
                .andReturn();
        String registerHtml = registerPage.getResponse().getContentAsString();
        assertThat(registerHtml).contains("id=\"google-remember-me\" name=\"rememberMe\" type=\"checkbox\" value=\"true\">");
    }

    @Test
    void oauthInitiationRedirectChainNavigatesToGoogleAuthorizationEndpointForLoginAndLinking() throws Exception {
        // 1. Google Login initiation chain: POST /oauth2/google -> /oauth2/authorization/google -> https://accounts.google.com/...
        MvcResult postLoginOauth = mockMvc.perform(post("/oauth2/google").with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/oauth2/authorization/google"))
                .andReturn();

        MockHttpSession oauthSession = (MockHttpSession) postLoginOauth.getRequest().getSession(false);
        MvcResult authRedirect = mockMvc.perform(get("/oauth2/authorization/google").session(oauthSession))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        String googleAuthUrl = authRedirect.getResponse().getRedirectedUrl();
        assertThat(googleAuthUrl).startsWith("https://accounts.google.com/o/oauth2/v2/auth?");
        assertThat(googleAuthUrl).contains("client_id=test-google-client-id");
        assertThat(googleAuthUrl).contains("state=");
        assertThat(googleAuthUrl).contains("nonce=");

        // 2. Authenticated Google Account Linking chain: POST /account/google/link/start -> /oauth2/authorization/google -> https://accounts.google.com/...
        userRepository.save(new User("Alice", "alice-link@example.com", passwordEncoder.encode("Password123")));
        MvcResult passwordLogin = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice-link@example.com")
                        .param("password", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andReturn();
        MockHttpSession userSession = (MockHttpSession) passwordLogin.getRequest().getSession(false);

        mockMvc.perform(post("/account/google/link/start")
                        .session(userSession)
                        .with(csrf())
                        .param("currentPassword", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/oauth2/authorization/google"));

        MvcResult linkAuthRedirect = mockMvc.perform(get("/oauth2/authorization/google").session(userSession))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(linkAuthRedirect.getResponse().getRedirectedUrl())
                .startsWith("https://accounts.google.com/o/oauth2/v2/auth?");
    }

    @Test
    void newGoogleUserRegistrationCreatesPasswordlessUserAndGrantsDashboardAndGroupAccess() throws Exception {
        OidcUser oidcUser = buildOidcUser("google-sub-101", "guser@example.com", "Google User", true);

        FairShareUserDetails principal = processOidc(oidcUser, new MockHttpSession());

        assertThat(principal.getId()).isNotNull();
        assertThat(principal.getPassword()).isNull();
        assertThat(principal.isHasPassword()).isFalse();

        User saved = userRepository.findById(principal.getId()).orElseThrow();
        assertThat(saved.getEmail()).isEqualTo("guser@example.com");
        assertThat(saved.getPasswordHash()).isNull();
        assertThat(externalIdentityRepository.findByProviderAndProviderSubject(AuthProvider.GOOGLE, "google-sub-101"))
                .isPresent();

        // Google-only user cannot authenticate via password login
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "guser@example.com")
                        .param("password", ""))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));

        // Google principal works across existing controllers
        OAuth2AuthenticationToken oauthAuth = new OAuth2AuthenticationToken(
                principal, principal.getAuthorities(), "google");

        mockMvc.perform(get("/dashboard").with(authentication(oauthAuth)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Google User")));

        mockMvc.perform(post("/groups")
                        .with(authentication(oauthAuth))
                        .with(csrf())
                        .param("name", "OAuth Group")
                        .param("category", "FRIENDS"))
                .andExpect(status().is3xxRedirection());

        assertThat(expenseGroupRepository.count()).isEqualTo(1);
    }

    @Test
    void returningGoogleUserMapsToSameInternalUserWithoutDuplicates() {
        OidcUser firstLogin = buildOidcUser("google-sub-202", "repeat@example.com", "Repeat User", true);
        FairShareUserDetails firstPrincipal = processOidc(firstLogin, new MockHttpSession());

        OidcUser secondLogin = buildOidcUser("google-sub-202", "repeat-renamed@example.com", "Renamed", true);
        FairShareUserDetails secondPrincipal = processOidc(secondLogin, new MockHttpSession());

        assertThat(secondPrincipal.getId()).isEqualTo(firstPrincipal.getId());
        assertThat(userRepository.count()).isEqualTo(1);
        assertThat(externalIdentityRepository.count()).isEqualTo(1);
    }

    @Test
    void unverifiedEmailIsRejected() throws Exception {
        OidcUser unverified = buildOidcUser("google-sub-303", "unverified@example.com", "Unverified", false);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> processOidc(unverified, new MockHttpSession()))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .satisfies(ex -> {
                    OAuth2AuthenticationException oauthEx = (OAuth2AuthenticationException) ex;
                    assertThat(oauthEx.getError().getErrorCode()).isEqualTo("unverified_email");
                    oauth2FailureHandler.onAuthenticationFailure(request, response, oauthEx);
                });

        assertThat(response.getRedirectedUrl()).isEqualTo("/login?oauthError=unverified_email");
        assertThat(userRepository.count()).isZero();
    }

    @Test
    void existingPasswordAccountIsNeverAutoLinkedByMatchingEmail() throws Exception {
        userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("Password123")));

        OidcUser matchingEmail = buildOidcUser("google-sub-404", "alice@example.com", "Alice Google", true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> processOidc(matchingEmail, new MockHttpSession()))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .satisfies(ex -> {
                    OAuth2AuthenticationException oauthEx = (OAuth2AuthenticationException) ex;
                    assertThat(oauthEx.getError().getErrorCode()).isEqualTo("account_exists_unlinked");
                    oauth2FailureHandler.onAuthenticationFailure(request, response, oauthEx);
                });

        assertThat(response.getRedirectedUrl()).isEqualTo("/login?oauthError=account_exists");
        assertThat(externalIdentityRepository.count()).isZero();
    }

    @Test
    void authenticatedPasswordOwnerCanVerifyPasswordAndLinkThenUnlinkGoogle() throws Exception {
        User alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("Password123")));

        MvcResult loginResult = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andReturn();

        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
        assertThat(session).isNotNull();

        // Wrong password must reject linking
        mockMvc.perform(post("/account/google/link/start")
                        .session(session)
                        .with(csrf())
                        .param("currentPassword", "WrongPassword"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/settings"));
        assertThat(session.getAttribute(FairShareOidcUserService.SESSION_GOOGLE_LINK_USER_ID)).isNull();

        // Correct password initiates linking
        mockMvc.perform(post("/account/google/link/start")
                        .session(session)
                        .with(csrf())
                        .param("currentPassword", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/oauth2/authorization/google"));
        assertThat(session.getAttribute(FairShareOidcUserService.SESSION_GOOGLE_LINK_USER_ID)).isEqualTo(alice.getId());

        // Simulate authenticated SecurityContext during OIDC callback
        FairShareUserDetails aliceDetails = new FairShareUserDetails(alice);
        SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        aliceDetails, null, aliceDetails.getAuthorities()));

        OidcUser googleUser = buildOidcUser("google-sub-505", "alice@example.com", "Alice", true);
        FairShareUserDetails linkedPrincipal = processOidc(googleUser, session);
        assertThat(linkedPrincipal.getId()).isEqualTo(alice.getId());

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setSession(session);
        MockHttpServletResponse res = new MockHttpServletResponse();
        oauth2SuccessHandler.onAuthenticationSuccess(req, res,
                new OAuth2AuthenticationToken(linkedPrincipal, linkedPrincipal.getAuthorities(), "google"));
        assertThat(res.getRedirectedUrl()).isEqualTo("/settings?linked=true");

        ExternalIdentity identity = externalIdentityRepository
                .findByProviderAndProviderSubject(AuthProvider.GOOGLE, "google-sub-505")
                .orElseThrow();
        assertThat(identity.getUser().getId()).isEqualTo(alice.getId());

        // Unlink succeeds because Alice has a password
        mockMvc.perform(post("/account/google/unlink")
                        .session(session)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/settings"));
        assertThat(externalIdentityRepository.count()).isZero();
    }

    @Test
    void googleLoginRespectsExplicitRememberMeConsentAndRestoresInternalIdentity() throws Exception {
        // 1. Without consent -> no remember-me cookie
        MvcResult startNoRemember = mockMvc.perform(post("/oauth2/google").with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/oauth2/authorization/google"))
                .andReturn();
        MockHttpSession sessionNoRemember = (MockHttpSession) startNoRemember.getRequest().getSession(false);

        OidcUser oidcUser = buildOidcUser("google-sub-606", "remember@example.com", "Remember Google", true);
        FairShareUserDetails principal = processOidc(oidcUser, sessionNoRemember);

        MockHttpServletRequest req1 = new MockHttpServletRequest();
        req1.setSession(sessionNoRemember);
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        oauth2SuccessHandler.onAuthenticationSuccess(req1, res1,
                new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "google"));

        assertThat(res1.getRedirectedUrl()).isEqualTo("/dashboard");
        assertThat(res1.getCookie("remember-me")).isNull();
        assertThat(persistentLoginRepository.count()).isZero();

        // 2. With explicit consent -> issues remember-me cookie & restores internal user after session loss
        MvcResult startWithRemember = mockMvc.perform(post("/oauth2/google")
                        .with(csrf())
                        .param("rememberMe", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/oauth2/authorization/google"))
                .andReturn();
        MockHttpSession sessionWithRemember = (MockHttpSession) startWithRemember.getRequest().getSession(false);

        MockHttpServletRequest req2 = new MockHttpServletRequest();
        req2.setSession(sessionWithRemember);
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        oauth2SuccessHandler.onAuthenticationSuccess(req2, res2,
                new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "google"));

        Cookie rememberCookie = res2.getCookie("remember-me");
        assertThat(rememberCookie).isNotNull();
        assertThat(rememberCookie.isHttpOnly()).isTrue();
        assertThat(persistentLoginRepository.count()).isEqualTo(1);

        // New sessionless request with only remember-me cookie restores Remember Google
        MvcResult restoredResult = mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", rememberCookie.getValue())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Remember Google")))
                .andReturn();

        // Logout revokes persistent token
        Cookie rotatedCookie = restoredResult.getResponse().getCookie("remember-me");
        MockHttpSession restoredSession = (MockHttpSession) restoredResult.getRequest().getSession(false);
        mockMvc.perform(post("/logout")
                        .session(restoredSession)
                        .cookie(new Cookie("remember-me", rotatedCookie != null ? rotatedCookie.getValue() : rememberCookie.getValue()))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?logout"));

        assertThat(persistentLoginRepository.count()).isZero();
    }

    @Test
    void preExistingH2NotNullPasswordHashIsMigratedAndAllowsNewGoogleUserRegistration() throws Exception {
        // Simulate a pre-Stage-15 local H2 database where users.password_hash was NOT NULL
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("ALTER TABLE users ALTER COLUMN password_hash SET NOT NULL");
        }

        h2SchemaCompatibilityInitializer.run(null);

        MockHttpSession session = new MockHttpSession();
        OidcUser brandNewUser = buildOidcUser("google-sub-707", "brandnew@gmail.com", "Brand New", true);
        FairShareUserDetails principal = processOidc(brandNewUser, session);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setSession(session);
        MockHttpServletResponse res = new MockHttpServletResponse();
        oauth2SuccessHandler.onAuthenticationSuccess(req, res,
                new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "google"));

        assertThat(res.getRedirectedUrl()).isEqualTo("/dashboard");
        User persisted = userRepository.findByEmail("brandnew@gmail.com").orElseThrow();
        assertThat(persisted.getPasswordHash()).isNull();
        assertThat(externalIdentityRepository.findByProviderAndProviderSubject(AuthProvider.GOOGLE, "google-sub-707"))
                .isPresent();
    }

    @Test
    void unexpectedOidcProcessingFailureWrapsInOAuth2AuthenticationExceptionAndRedirectsWithError() throws Exception {
        OidcUser invalidSub = buildOidcUser("", "broken@gmail.com", "Broken", true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> processOidc(invalidSub, new MockHttpSession()))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .satisfies(ex -> oauth2FailureHandler.onAuthenticationFailure(
                        request, response, (OAuth2AuthenticationException) ex));

        assertThat(response.getRedirectedUrl()).isEqualTo("/login?oauthError=failed");
    }

    @Test
    void concurrentFirstTimeGoogleRegistrationsProduceSingleUserAndIdentity() throws Exception {
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    OidcUser oidcUser = buildOidcUser(
                            "google-sub-concurrent", "concurrent-g@example.com", "Concurrent Google", true);
                    return processOidc(oidcUser, new MockHttpSession()).getId();
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Long> userIds = new ArrayList<>();
            for (Future<Long> f : futures) {
                userIds.add(f.get(10, TimeUnit.SECONDS));
            }
            assertThat(userIds).hasSize(threads);
            assertThat(userIds.stream().distinct().count()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }

        assertThat(userRepository.count()).isEqualTo(1);
        assertThat(externalIdentityRepository.count()).isEqualTo(1);
    }

    private FairShareUserDetails processOidc(OidcUser oidcUser, MockHttpSession session) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setSession(session);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
        try {
            return fairShareOidcUserService.processOidcUser(oidcUser);
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    private OidcUser buildOidcUser(String sub, String email, String name, boolean emailVerified) {
        Map<String, Object> claims = Map.of(
                "sub", sub,
                "email", email,
                "email_verified", emailVerified,
                "name", name,
                "iss", "https://accounts.google.com",
                "aud", List.of("test-google-client-id")
        );
        OidcIdToken idToken = new OidcIdToken(
                "mock-id-token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                claims);
        return new DefaultOidcUser(List.of(), idToken, "sub");
    }
}
