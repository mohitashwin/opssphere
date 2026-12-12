package com.opssphere.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Error body per docs/ARCHITECTURE.md §7.
 */
public record ApiError(
        String timestamp,
        int status,
        String error,
        String code,
        String message,
        String path,
        java.util.List<FieldError> fieldErrors) {

    public record FieldError(String field, String message) {
    }

    public static ApiError of(HttpStatus status, String code, String message, String path) {
        return new ApiError(
                java.time.Instant.now().toString(),
                status.value(),
                status.getReasonPhrase(),
                code,
                message,
                path,
                null);
    }
}
