package com.fairshare.service;

public class AlreadyGroupMemberException extends RuntimeException {

    public AlreadyGroupMemberException(String message) {
        super(message);
    }
}
