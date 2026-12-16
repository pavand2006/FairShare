package com.fairshare.service;

public record EmailSendResult(
        Status status,
        String messageId,
        String errorReason) {

    public enum Status {
        SENT,
        DISABLED,
        FAILED
    }

    public static EmailSendResult sent(String messageId) {
        return new EmailSendResult(Status.SENT, messageId, null);
    }

    public static EmailSendResult disabled() {
        return new EmailSendResult(Status.DISABLED, null, null);
    }

    public static EmailSendResult failed(String errorReason) {
        return new EmailSendResult(Status.FAILED, null, errorReason);
    }

    public boolean isSent() {
        return status == Status.SENT;
    }
}
