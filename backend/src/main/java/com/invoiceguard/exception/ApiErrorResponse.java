package com.invoiceguard.exception;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String errorCode,
        String message,
        String path,
        List<String> details
) {
    public static ApiErrorResponse of(int status, String errorCode, String message, String path) {
        return new ApiErrorResponse(Instant.now(), status, errorCode, message, path, List.of());
    }

    public static ApiErrorResponse of(int status, String errorCode, String message, String path, List<String> details) {
        return new ApiErrorResponse(Instant.now(), status, errorCode, message, path, details == null ? List.of() : List.copyOf(details));
    }
}
