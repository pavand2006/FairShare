package com.fairshare.service;

public record EmailMessage(
        String toEmail,
        String toName,
        String subject,
        String htmlContent,
        String textContent) {

    public EmailMessage {
        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException("Recipient email is required.");
        }
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Email subject is required.");
        }
        boolean hasHtml = htmlContent != null && !htmlContent.isBlank();
        boolean hasText = textContent != null && !textContent.isBlank();
        if (!hasHtml && !hasText) {
            throw new IllegalArgumentException("At least one of HTML content or plain-text content is required.");
        }
    }
}
