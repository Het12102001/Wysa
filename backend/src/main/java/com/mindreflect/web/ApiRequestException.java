package com.mindreflect.web;

import java.util.Map;

public class ApiRequestException extends RuntimeException {

    private final ApiError error;

    public ApiRequestException(int status, String code, String message) {
        super(message);
        this.error = new ApiError(status, code, message);
    }

    public ApiRequestException(Map<String, String> fields) {
        super("Please correct the highlighted fields.");
        this.error = new ApiError(400, "VALIDATION_ERROR", getMessage(), fields);
    }

    public ApiError error() {
        return error;
    }

    public static ApiRequestException authenticationRequired() {
        return new ApiRequestException(401, "AUTHENTICATION_REQUIRED", "Sign in to continue.");
    }
}
