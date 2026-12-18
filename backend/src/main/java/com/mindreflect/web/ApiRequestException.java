package com.mindreflect.web;

import java.util.Map;

public class ApiRequestException extends RuntimeException {

    private final ApiError error;
    private final long retryAfterSeconds;

    public ApiRequestException(int status, String code, String message) {
        this(status, code, message, 0);
    }

    public ApiRequestException(int status, String code, String message, long retryAfterSeconds) {
        super(message);
        this.error = new ApiError(status, code, message);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public ApiRequestException(Map<String, String> fields) {
        super("Please correct the highlighted fields.");
        this.error = new ApiError(400, "VALIDATION_ERROR", getMessage(), fields);
        this.retryAfterSeconds = 0;
    }

    public ApiError error() {
        return error;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    public static ApiRequestException authenticationRequired() {
        return new ApiRequestException(401, "AUTHENTICATION_REQUIRED", "Sign in to continue.");
    }
}
