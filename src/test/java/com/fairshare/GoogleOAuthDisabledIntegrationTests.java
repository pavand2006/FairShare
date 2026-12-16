package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fairshare.model.User;
import com.fairshare.repository.UserRepository;
import com.fairshare.security.AuthRateLimitFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:fairshare_oauth_disabled_test;DB_CLOSE_DELAY=-1",
        "GOOGLE_CLIENT_ID=",
        "GOOGLE_CLIENT_SECRET="
})
class GoogleOAuthDisabledIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AuthRateLimitFilter authRateLimitFilter;

    @BeforeEach
    void setUp() {
        authRateLimitFilter.reset();
        userRepository.deleteAll();
        userRepository.save(new User("Bob", "bob@example.com", passwordEncoder.encode("Password123")));
    }

    @Test
    void googleButtonIsHiddenCspRemainsStrictSelfAndPasswordLoginWorksWhenCredentialsAreAbsent() throws Exception {
        MvcResult loginPage = mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Continue with Google"))))
                .andReturn();

        String csp = loginPage.getResponse().getHeader("Content-Security-Policy");
        assertThat(csp).contains("form-action 'self'");
        assertThat(csp).doesNotContain("accounts.google.com");

        mockMvc.perform(get("/register"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Continue with Google"))));

        mockMvc.perform(post("/oauth2/google").with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?oauthError=disabled"));

        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "bob@example.com")
                        .param("password", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"));
    }
}
