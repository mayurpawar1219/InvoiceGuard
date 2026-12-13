package com.invoiceguard.exception;

public class InvoiceStateException extends RuntimeException {

    private final String errorCode;

    public InvoiceStateException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
