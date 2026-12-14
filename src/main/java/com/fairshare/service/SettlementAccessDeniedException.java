package com.fairshare.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.FORBIDDEN)
public class SettlementAccessDeniedException extends RuntimeException {

    public SettlementAccessDeniedException(String message) {
        super(message);
    }
}
