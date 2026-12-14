package com.fairshare.service;

public class InvalidSettlementException extends RuntimeException {

    private final String field;

    public InvalidSettlementException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String getField() {
        return field;
    }
}
