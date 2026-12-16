package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fairshare.config.EmailConfig;
import com.fairshare.config.EmailProperties;
import com.fairshare.service.BrevoEmailService;
import com.fairshare.service.EmailMessage;
import com.fairshare.service.EmailSendResult;
import com.fairshare.service.EmailService;
import com.fairshare.service.NoOpEmailService;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:fairshare_email_test;DB_CLOSE_DELAY=-1",
        "fairshare.email.enabled=false",
        "EMAIL_ENABLED=false",
        "BREVO_API_KEY=",
        "EMAIL_FROM_ADDRESS="
})
class EmailServiceIntegrationTests {

    @Autowired
    private EmailService emailService;

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(EmailConfig.class);

    @Test
    void disabledByDefaultUsesNoOpEmailServiceAndSkipsDelivery() {
        assertThat(emailService).isInstanceOf(NoOpEmailService.class);
        assertThat(emailService.isEnabled()).isFalse();

        EmailSendResult result = emailService.send(new EmailMessage(
                "alice@example.com",
                "Alice",
                "Security alert",
                "<p>Hello</p>",
                "Hello"));

        assertThat(result.status()).isEqualTo(EmailSendResult.Status.DISABLED);
        assertThat(result.isSent()).isFalse();
        assertThat(result.messageId()).isNull();
    }

    @Test
    void enabledWithoutRequiredConfigFailsClearlyAtStartup() {
        contextRunner
                .withPropertyValues(
                        "fairshare.email.enabled=true",
                        "fairshare.email.from-address=noreply@fairshare.test")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalStateException.class)
                            .rootCause()
                            .hasMessageContaining("BREVO_API_KEY");
                });

        contextRunner
                .withPropertyValues(
                        "fairshare.email.enabled=true",
                        "fairshare.email.brevo-api-key=dummy-test-key")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalStateException.class)
                            .rootCause()
                            .hasMessageContaining("EMAIL_FROM_ADDRESS");
                });
    }

    @Test
    void brevoEmailServiceSendsExpectedPayloadAndParsesMessageId() {
        EmailProperties properties = testProperties("https://api.brevo.com");
        RestClient.Builder builder = RestClient.builder().baseUrl(properties.getBrevoBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        BrevoEmailService brevo = new BrevoEmailService(properties, builder.build());

        server.expect(once(), requestTo("https://api.brevo.com/v3/smtp/email"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("api-key", "dummy-test-key"))
                .andExpect(jsonPath("$.sender.email").value("noreply@fairshare.test"))
                .andExpect(jsonPath("$.sender.name").value("FairShare"))
                .andExpect(jsonPath("$.to[0].email").value("alice@example.com"))
                .andExpect(jsonPath("$.to[0].name").value("Alice"))
                .andExpect(jsonPath("$.subject").value("Welcome"))
                .andExpect(jsonPath("$.htmlContent").value("<p>Hello Alice</p>"))
                .andExpect(jsonPath("$.textContent").value("Hello Alice"))
                .andRespond(withSuccess("{\"messageId\":\"<msg-123@brevo.test>\"}", MediaType.APPLICATION_JSON));

        EmailSendResult result = brevo.send(new EmailMessage(
                "alice@example.com",
                "Alice",
                "Welcome",
                "<p>Hello Alice</p>",
                "Hello Alice"));

        server.verify();
        assertThat(brevo.isEnabled()).isTrue();
        assertThat(result.isSent()).isTrue();
        assertThat(result.status()).isEqualTo(EmailSendResult.Status.SENT);
        assertThat(result.messageId()).isEqualTo("<msg-123@brevo.test>");
        assertThat(result.errorReason()).isNull();
    }

    @Test
    void brevoApiRejectionReturnsFailedWithoutRetrying() {
        EmailProperties properties = testProperties("https://api.brevo.com");
        RestClient.Builder builder = RestClient.builder().baseUrl(properties.getBrevoBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        BrevoEmailService brevo = new BrevoEmailService(properties, builder.build());

        server.expect(once(), requestTo("https://api.brevo.com/v3/smtp/email"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"internal error\"}"));

        EmailSendResult result = brevo.send(new EmailMessage(
                "alice@example.com",
                null,
                "Alert",
                null,
                "Plain text alert"));

        server.verify();
        assertThat(result.status()).isEqualTo(EmailSendResult.Status.FAILED);
        assertThat(result.isSent()).isFalse();
        assertThat(result.errorReason()).contains("500");
    }

    @Test
    void brevoTimeoutReturnsFailedWithoutRetrying() {
        EmailProperties properties = testProperties("https://api.brevo.com");
        RestClient.Builder builder = RestClient.builder().baseUrl(properties.getBrevoBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        BrevoEmailService brevo = new BrevoEmailService(properties, builder.build());

        server.expect(once(), requestTo("https://api.brevo.com/v3/smtp/email"))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        EmailSendResult result = brevo.send(new EmailMessage(
                "alice@example.com",
                "Alice",
                "Timeout test",
                "<p>Body</p>",
                "Body"));

        server.verify();
        assertThat(result.status()).isEqualTo(EmailSendResult.Status.FAILED);
        assertThat(result.isSent()).isFalse();
        assertThat(result.errorReason()).contains("timed out");
    }

    @Test
    void enabledWithValidConfigCreatesBrevoEmailServiceBean() {
        contextRunner
                .withPropertyValues(
                        "fairshare.email.enabled=true",
                        "fairshare.email.brevo-api-key=dummy-test-key",
                        "fairshare.email.from-address=noreply@fairshare.test",
                        "fairshare.email.from-name=FairShare",
                        "fairshare.email.connect-timeout-ms=3000",
                        "fairshare.email.read-timeout-ms=4000")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(EmailService.class);
                    EmailService bean = context.getBean(EmailService.class);
                    assertThat(bean).isInstanceOf(BrevoEmailService.class);
                    assertThat(bean.isEnabled()).isTrue();
                });
    }

    private EmailProperties testProperties(String baseUrl) {
        EmailProperties properties = new EmailProperties();
        properties.setEnabled(true);
        properties.setBrevoApiKey("dummy-test-key");
        properties.setFromAddress("noreply@fairshare.test");
        properties.setFromName("FairShare");
        properties.setBrevoBaseUrl(baseUrl);
        return properties;
    }
}
