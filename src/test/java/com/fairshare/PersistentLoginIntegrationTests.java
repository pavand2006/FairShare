package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fairshare.model.PersistentLogin;
import com.fairshare.model.User;
import com.fairshare.repository.PersistentLoginRepository;
import com.fairshare.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_remember_me_test;DB_CLOSE_DELAY=-1")
class PersistentLoginIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PersistentLoginRepository persistentLoginRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        persistentLoginRepository.deleteAll();
        userRepository.deleteAll();
        userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("Password123")));
    }

    @Test
    void loginWithRememberMeIssuesCookiePersistsTokenAndRestoresAfterSessionLoss() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "Password123")
                        .param("remember-me", "on"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andReturn();

        Cookie rememberCookie = loginResult.getResponse().getCookie("remember-me");
        assertThat(rememberCookie).isNotNull();
        assertThat(rememberCookie.isHttpOnly()).isTrue();
        assertThat(rememberCookie.getAttribute("SameSite")).isEqualTo("Lax");
        assertThat(rememberCookie.getMaxAge()).isEqualTo(30 * 24 * 60 * 60);

        assertThat(persistentLoginRepository.count()).isEqualTo(1);
        PersistentLogin stored = persistentLoginRepository.findAll().get(0);
        String initialToken = stored.getToken();

        // Simulate browser restart / session expiration: new request with ONLY remember-me cookie, no JSESSIONID
        MvcResult restoredResult = mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", rememberCookie.getValue())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Alice")))
                .andReturn();

        // Token must rotate on use
        PersistentLogin rotated = persistentLoginRepository.findById(stored.getSeries()).orElseThrow();
        assertThat(rotated.getToken()).isNotEqualTo(initialToken);
        Cookie rotatedCookie = restoredResult.getResponse().getCookie("remember-me");
        assertThat(rotatedCookie).isNotNull();
        assertThat(rotatedCookie.getValue()).isNotEqualTo(rememberCookie.getValue());
    }

    @Test
    void ordinaryLoginWithoutRememberMeDoesNotIssuePersistentToken() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andReturn();

        assertThat(loginResult.getResponse().getCookie("remember-me")).isNull();
        assertThat(persistentLoginRepository.count()).isZero();
    }

    @Test
    void expiredRememberMeTokenIsRejected() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "Password123")
                        .param("remember-me", "on"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        Cookie rememberCookie = loginResult.getResponse().getCookie("remember-me");
        assertThat(rememberCookie).isNotNull();

        PersistentLogin stored = persistentLoginRepository.findAll().get(0);
        stored.setLastUsed(Instant.now().minus(31, ChronoUnit.DAYS));
        persistentLoginRepository.save(stored);

        mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", rememberCookie.getValue())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void tamperedRememberMeTokenIsRejectedAndRevokesSeries() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "Password123")
                        .param("remember-me", "on"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        PersistentLogin stored = persistentLoginRepository.findAll().get(0);
        String tamperedRaw = URLEncoder.encode(stored.getSeries(), StandardCharsets.UTF_8)
                + ":" + URLEncoder.encode("tampered-invalid-token", StandardCharsets.UTF_8);
        String tamperedEncoded = Base64.getEncoder().encodeToString(tamperedRaw.getBytes(StandardCharsets.UTF_8));

        MvcResult theftResult = mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", tamperedEncoded)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?rememberMeInvalid"))
                .andReturn();

        Cookie cleared = theftResult.getResponse().getCookie("remember-me");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();

        // Theft detection removes user's persistent tokens
        assertThat(persistentLoginRepository.count()).isZero();
    }

    @Test
    void rememberMeHandlesAndDetectsTamperingForSeriesWithBase64SpecialCharacters() throws Exception {
        String specialSeries = "series+with/special==";
        String validToken = "token+with/special==";
        persistentLoginRepository.save(new PersistentLogin(
                specialSeries,
                "alice@example.com",
                validToken,
                Instant.now()));

        String validRaw = URLEncoder.encode(specialSeries, StandardCharsets.UTF_8)
                + ":" + URLEncoder.encode(validToken, StandardCharsets.UTF_8);
        String validCookie = Base64.getEncoder().encodeToString(validRaw.getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", validCookie)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Alice")));

        String tamperedRaw = URLEncoder.encode(specialSeries, StandardCharsets.UTF_8)
                + ":" + URLEncoder.encode("wrong-token", StandardCharsets.UTF_8);
        String tamperedCookie = Base64.getEncoder().encodeToString(tamperedRaw.getBytes(StandardCharsets.UTF_8));

        MvcResult theftResult = mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", tamperedCookie)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?rememberMeInvalid"))
                .andReturn();

        Cookie cleared = theftResult.getResponse().getCookie("remember-me");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();

        assertThat(persistentLoginRepository.count()).isZero();
    }

    @Test
    void logoutRevokesRememberMeTokenAndClearsCookie() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "Password123")
                        .param("remember-me", "on"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        Cookie rememberCookie = loginResult.getResponse().getCookie("remember-me");
        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
        assertThat(rememberCookie).isNotNull();
        assertThat(persistentLoginRepository.count()).isEqualTo(1);

        MvcResult logoutResult = mockMvc.perform(post("/logout")
                        .session(session)
                        .cookie(new Cookie("remember-me", rememberCookie.getValue()))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?logout"))
                .andReturn();

        assertThat(persistentLoginRepository.count()).isZero();
        Cookie cleared = logoutResult.getResponse().getCookie("remember-me");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();

        // Replaying old cookie after logout fails
        mockMvc.perform(get("/dashboard")
                        .cookie(new Cookie("remember-me", rememberCookie.getValue())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }
}
