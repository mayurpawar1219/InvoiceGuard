package com.invoiceguard.exception;

public class InvalidFileException extends RuntimeException {

    private final String errorCode;

    public InvalidFileException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
