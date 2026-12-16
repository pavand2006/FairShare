package com.fairshare.service;

import com.fairshare.config.EmailProperties;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

public class BrevoEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(BrevoEmailService.class);
    private static final String BREVO_SEND_PATH = "/v3/smtp/email";
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {};

    private static final int MAX_MESSAGE_ID_LENGTH = 128;

    private final EmailProperties properties;
    private final RestClient restClient;

    public BrevoEmailService(EmailProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    @Override
    public EmailSendResult send(EmailMessage message) {
        if (message == null) {
            throw new IllegalArgumentException("Email message must not be null.");
        }

        Map<String, Object> payload = buildPayload(message);
        String maskedRecipient = NoOpEmailService.maskRecipient(message.toEmail());

        try {
            Map<String, Object> responseBody = restClient.post()
                    .uri(BREVO_SEND_PATH)
                    .header("api-key", properties.getBrevoApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(MAP_TYPE);

            String messageId = responseBody != null && responseBody.get("messageId") != null
                    ? sanitizeMessageId(String.valueOf(responseBody.get("messageId")))
                    : null;
            log.info("Transactional email accepted by provider for {} (messageId={})", maskedRecipient, messageId);
            return EmailSendResult.sent(messageId);
        } catch (RestClientResponseException ex) {
            int statusCode = ex.getStatusCode().value();
            log.warn("Transactional email rejected by provider for {} with HTTP {}", maskedRecipient, statusCode);
            return EmailSendResult.failed("Email provider returned HTTP " + statusCode);
        } catch (ResourceAccessException ex) {
            log.warn("Transactional email delivery timed out or could not reach provider for {} ({})",
                    maskedRecipient, ex.getClass().getSimpleName());
            return EmailSendResult.failed("Email provider request timed out or failed");
        } catch (RestClientException ex) {
            log.warn("Transactional email delivery failed for {} ({})",
                    maskedRecipient, ex.getClass().getSimpleName());
            return EmailSendResult.failed("Email provider request failed");
        }
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    static String sanitizeMessageId(String rawMessageId) {
        if (rawMessageId == null) {
            return null;
        }
        StringBuilder cleaned = new StringBuilder(Math.min(rawMessageId.length(), MAX_MESSAGE_ID_LENGTH));
        for (int i = 0; i < rawMessageId.length() && cleaned.length() < MAX_MESSAGE_ID_LENGTH; i++) {
            char ch = rawMessageId.charAt(i);
            if ((ch >= 'a' && ch <= 'z')
                    || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9')
                    || ch == '.' || ch == '_' || ch == '-' || ch == '@' || ch == '<' || ch == '>' || ch == '+') {
                cleaned.append(ch);
            }
        }
        return cleaned.isEmpty() ? null : cleaned.toString();
    }

    private Map<String, Object> buildPayload(EmailMessage message) {
        Map<String, Object> sender = new LinkedHashMap<>();
        sender.put("name", properties.getFromName().trim());
        sender.put("email", properties.getFromAddress().trim());

        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("email", message.toEmail().trim());
        if (message.toName() != null && !message.toName().isBlank()) {
            recipient.put("name", message.toName().trim());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sender", sender);
        body.put("to", List.of(recipient));
        body.put("subject", message.subject());
        if (message.htmlContent() != null && !message.htmlContent().isBlank()) {
            body.put("htmlContent", message.htmlContent());
        }
        if (message.textContent() != null && !message.textContent().isBlank()) {
            body.put("textContent", message.textContent());
        }
        return body;
    }
}
