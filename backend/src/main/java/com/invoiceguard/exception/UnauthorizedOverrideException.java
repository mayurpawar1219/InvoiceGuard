package com.invoiceguard.exception;

public class UnauthorizedOverrideException extends RuntimeException {

    public UnauthorizedOverrideException(String message) {
        super(message);
    }
}