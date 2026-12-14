package com.fairshare.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.FORBIDDEN)
public class ExpenseAccessDeniedException extends RuntimeException {

    public ExpenseAccessDeniedException(String message) {
        super(message);
    }
}
