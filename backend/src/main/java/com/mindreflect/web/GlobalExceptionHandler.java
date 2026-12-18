package com.mindreflect.web;

import java.util.LinkedHashMap;
import java.util.Map;

import com.mindreflect.auth.registration.DuplicateEmailException;
import com.mindreflect.auth.login.InvalidLoginPasswordException;
import com.mindreflect.security.AuthRateLimiter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String SERVER_MESSAGE = "Something went wrong. Please try again.";

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> fields = new LinkedHashMap<>();
        exception.getBindingResult().getFieldErrors().forEach(error ->
                fields.merge(error.getField(), error.getDefaultMessage(),
                        (existing, next) -> "NotBlank".equals(error.getCode()) ? next : existing));
        return new ResponseEntity<>(new ApiError(status.value(), "VALIDATION_ERROR",
                "Please correct the highlighted fields.", fields), headers, status);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException exception, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return new ResponseEntity<>(new ApiError(status.value(), "INVALID_JSON",
                "Send a valid JSON object with the required fields."), headers, status);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            LOG.error("Request failed ({})", exception.getClass().getSimpleName());
            return new ResponseEntity<>(new ApiError(status.value(), "SERVER_ERROR", SERVER_MESSAGE), headers, status);
        }
        return new ResponseEntity<>(new ApiError(status.value(), "REQUEST_ERROR", "The request could not be accepted."),
                headers, status);
    }

    @ExceptionHandler(DuplicateEmailException.class)
    ResponseEntity<ApiError> duplicateEmail(DuplicateEmailException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError(409, "EMAIL_ALREADY_REGISTERED",
                exception.getMessage(), Map.of("email", exception.getMessage())));
    }

    @ExceptionHandler(InvalidLoginPasswordException.class)
    ResponseEntity<ApiError> invalidLoginPassword() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(new ApiError(400, "VALIDATION_ERROR",
                "Please correct the highlighted fields.", Map.of("password", "Use a valid password of up to 72 UTF-8 bytes.")));
    }

    @ExceptionHandler(AuthRateLimiter.LimitExceeded.class)
    ResponseEntity<ApiError> rateLimited(AuthRateLimiter.LimitExceeded exception) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(exception.retryAfterSeconds()))
                .body(new ApiError(429, "RATE_LIMITED", "Too many attempts. Please wait and try again."));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpected(Exception exception) {
        LOG.error("Request failed ({})", exception.getClass().getSimpleName());
        return ResponseEntity.internalServerError().body(new ApiError(500, "SERVER_ERROR", SERVER_MESSAGE));
    }

    @ExceptionHandler(ApiRequestException.class)
    ResponseEntity<ApiError> requestRejected(ApiRequestException exception) {
        var response = ResponseEntity.status(exception.error().status()).cacheControl(CacheControl.noStore());
        if (exception.retryAfterSeconds() > 0) {
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(exception.retryAfterSeconds()));
        }
        return response.body(exception.error());
    }
}
