package com.fairshare.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class NoOpEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(NoOpEmailService.class);

    @Override
    public EmailSendResult send(EmailMessage message) {
        if (message == null) {
            throw new IllegalArgumentException("Email message must not be null.");
        }
        log.debug("Transactional email disabled; skipped delivery to {}", maskRecipient(message.toEmail()));
        return EmailSendResult.disabled();
    }

    @Override
    public boolean isEnabled() {
        return false;
    }

    static String maskRecipient(String email) {
        if (email == null) {
            return "***";
        }
        int atIdx = email.indexOf('@');
        if (atIdx < 0) {
            return "***";
        }
        return "***" + email.substring(atIdx);
    }
}
