package com.invoiceguard.exception;

import org.springframework.http.HttpStatus;

public class AiExtractionException extends RuntimeException {

    public enum FailureCategory {
        NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "AI_PROVIDER_NOT_CONFIGURED"),
        CAPACITY_EXHAUSTED(HttpStatus.SERVICE_UNAVAILABLE, "AI_EXTRACTION_BUSY"),
        TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "AI_EXTRACTION_TIMEOUT"),
        RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "AI_RATE_LIMITED"),
        INVALID_CREDENTIALS(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_AUTH_FAILED"),
        INVALID_RESPONSE(HttpStatus.BAD_GATEWAY, "AI_INVALID_RESPONSE"),
        PROVIDER_ERROR(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_ERROR");

        private final HttpStatus httpStatus;
        private final String errorCode;

        FailureCategory(HttpStatus httpStatus, String errorCode) {
            this.httpStatus = httpStatus;
            this.errorCode = errorCode;
        }

        public HttpStatus getHttpStatus() {
            return httpStatus;
        }

        public String getErrorCode() {
            return errorCode;
        }
    }

    private final FailureCategory category;

    public AiExtractionException(FailureCategory category, String message) {
        super(message);
        this.category = category;
    }

    public AiExtractionException(FailureCategory category, String message, Throwable cause) {
        super(message, cause);
        this.category = category;
    }

    public FailureCategory getCategory() {
        return category;
    }
}
