package com.fairshare.service;

public class InvalidExpenseException extends RuntimeException {

    private final String field;

    public InvalidExpenseException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String getField() {
        return field;
    }
}
