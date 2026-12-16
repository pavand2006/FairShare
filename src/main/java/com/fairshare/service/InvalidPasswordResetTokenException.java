package com.fairshare.service;

public class InvalidPasswordResetTokenException extends RuntimeException {

    public InvalidPasswordResetTokenException() {
        super("Invalid or expired password reset link.");
    }

    public InvalidPasswordResetTokenException(String message) {
        super(message);
    }
}
