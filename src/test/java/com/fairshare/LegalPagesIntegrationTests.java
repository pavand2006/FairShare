package com.fairshare;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_legal_test;DB_CLOSE_DELAY=-1")
class LegalPagesIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void privacyPageIsPubliclyAccessibleWithSecurityHeadersAndExpectedContent() throws Exception {
        mockMvc.perform(get("/privacy"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(content().string(containsString("Privacy Policy")))
                .andExpect(content().string(containsString("BCrypt")))
                .andExpect(content().string(containsString("Google")))
                .andExpect(content().string(containsString("Brevo")))
                .andExpect(content().string(containsString("Render")))
                .andExpect(content().string(containsString("Neon PostgreSQL")))
                .andExpect(content().string(containsString("JSESSIONID")))
                .andExpect(content().string(containsString("remember-me")))
                .andExpect(content().string(containsString("mailto:fairshare1912@gmail.com")))
                .andExpect(content().string(containsString("Automated data export and self-service account deletion are not currently available")))
                .andExpect(content().string(containsString("access, correction, or deletion")))
                .andExpect(content().string(containsString("financial record integrity")))
                .andExpect(content().string(not(containsString("fairshare-support@example.com"))));
    }

    @Test
    void termsPageIsPubliclyAccessibleWithSecurityHeadersAndExpectedContent() throws Exception {
        mockMvc.perform(get("/terms"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(content().string(containsString("Terms of Service")))
                .andExpect(content().string(containsString("does not process")))
                .andExpect(content().string(containsString("Group Membership")))
                .andExpect(content().string(containsString("Account Security")))
                .andExpect(content().string(containsString("mailto:fairshare1912@gmail.com")))
                .andExpect(content().string(not(containsString("fairshare-support@example.com"))));
    }

    @Test
    void publicEntryPagesLinkToPrivacyAndTermsAndDashboardRemainsProtected() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/privacy\"")))
                .andExpect(content().string(containsString("href=\"/terms\"")));

        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/privacy\"")))
                .andExpect(content().string(containsString("href=\"/terms\"")));

        mockMvc.perform(get("/register"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/privacy\"")))
                .andExpect(content().string(containsString("href=\"/terms\"")));

        mockMvc.perform(get("/dashboard"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }
}
