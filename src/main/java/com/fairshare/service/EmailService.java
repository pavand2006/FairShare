package com.fairshare.service;

public interface EmailService {

    EmailSendResult send(EmailMessage message);

    boolean isEnabled();
}
