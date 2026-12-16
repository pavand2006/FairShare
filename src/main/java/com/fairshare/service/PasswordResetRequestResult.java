package com.fairshare.service;

public record PasswordResetRequestResult(Status status, String message) {

    public static final String GENERIC_ACCEPTED_MESSAGE =
            "If an eligible account with that email exists, a password reset link has been sent.";

    public static final String RATE_LIMITED_MESSAGE =
            "Too many password reset requests. Please try again later.";

    public enum Status {
        ACCEPTED,
        RATE_LIMITED
    }

    public static PasswordResetRequestResult accepted() {
        return new PasswordResetRequestResult(Status.ACCEPTED, GENERIC_ACCEPTED_MESSAGE);
    }

    public static PasswordResetRequestResult rateLimited() {
        return new PasswordResetRequestResult(Status.RATE_LIMITED, RATE_LIMITED_MESSAGE);
    }
}
