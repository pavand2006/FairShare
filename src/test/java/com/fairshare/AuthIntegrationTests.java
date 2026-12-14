package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.logout;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.fairshare.model.User;
import com.fairshare.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_test;DB_CLOSE_DELAY=-1")
class AuthIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        userRepository.deleteAll();
    }

    @Test
    void landingPageShowsLoginAndRegisterLinks() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("FairShare")))
                .andExpect(content().string(containsString("/login")))
                .andExpect(content().string(containsString("/register")));
    }

    @Test
    void successfulRegistrationNormalizesEmailAndHashesPassword() throws Exception {
        mockMvc.perform(post("/register")
                        .with(csrf())
                        .param("name", "  Alice Johnson  ")
                        .param("email", "  Alice.Johnson@Example.COM ")
                        .param("password", "StrongPass123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        User saved = userRepository.findByEmail("alice.johnson@example.com").orElseThrow();
        assertThat(saved.getName()).isEqualTo("Alice Johnson");
        assertThat(saved.getEmail()).isEqualTo("alice.johnson@example.com");
        assertThat(saved.getPasswordHash()).isNotEqualTo("StrongPass123");
        assertThat(passwordEncoder.matches("StrongPass123", saved.getPasswordHash())).isTrue();
        assertThat(saved.getCreatedAt()).isNotNull();
    }

    @Test
    void duplicateEmailRegistrationIsRejectedCaseInsensitively() throws Exception {
        userRepository.save(new User("Bob", "bob@example.com", passwordEncoder.encode("StrongPass123")));

        mockMvc.perform(post("/register")
                        .with(csrf())
                        .param("name", "Bob Two")
                        .param("email", "  BOB@Example.com ")
                        .param("password", "AnotherPass123"))
                .andExpect(status().isOk())
                .andExpect(view().name("register"))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "email"));

        assertThat(userRepository.count()).isEqualTo(1);
    }

    @Test
    void invalidRegistrationInputsReturnValidationErrors() throws Exception {
        mockMvc.perform(post("/register")
                        .with(csrf())
                        .param("name", " ")
                        .param("email", "not-an-email")
                        .param("password", "short"))
                .andExpect(status().isOk())
                .andExpect(view().name("register"))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "name", "email", "password"));

        assertThat(userRepository.count()).isZero();
    }

    @Test
    void dashboardRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/dashboard"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
    }

    @Test
    void loginSuccessAccessesDashboardAndLogoutInvalidatesSession() throws Exception {
        userRepository.save(new User("Carol", "carol@example.com", passwordEncoder.encode("SecretPass99")));

        MvcResult loginResult = mockMvc.perform(formLogin("/login")
                        .user("email", "  CAROL@Example.COM ")
                        .password("SecretPass99"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andReturn();

        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
        assertThat(session).isNotNull();

        mockMvc.perform(get("/dashboard").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Carol")))
                .andExpect(content().string(containsString("Overview")))
                .andExpect(content().string(containsString("Groups")))
                .andExpect(content().string(containsString("Expenses")))
                .andExpect(content().string(containsString("Activity")))
                .andExpect(content().string(containsString("Settings")))
                .andExpect(content().string(containsString("Logout")))
                .andExpect(content().string(containsString("Total Balance")))
                .andExpect(content().string(containsString("Amount Owed")))
                .andExpect(content().string(containsString("Amount Receivable")))
                .andExpect(content().string(containsString("₹0.00")))
                .andExpect(content().string(containsString("Create Group")))
                .andExpect(content().string(containsString("Add Expense")))
                .andExpect(content().string(containsString("No groups yet")))
                .andExpect(content().string(containsString("No recent activity")));

        mockMvc.perform(post("/logout").with(csrf()).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?logout"));

        mockMvc.perform(get("/dashboard").session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
    }

    @Test
    void failedLoginRedirectsToLoginError() throws Exception {
        userRepository.save(new User("Carol", "carol@example.com", passwordEncoder.encode("SecretPass99")));

        mockMvc.perform(formLogin("/login")
                        .user("email", "carol@example.com")
                        .password("WrongPassword"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void h2ConsoleIsDisabled() throws Exception {
        mockMvc.perform(get("/h2-console"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
    }
}
