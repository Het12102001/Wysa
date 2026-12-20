package com.mindreflect.verification;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import com.mindreflect.notifications.NotificationEmailProvider;
import com.mindreflect.security.AuthRateLimiter;
import com.mindreflect.web.ApiRequestException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static com.mindreflect.security.AuthRoutes.EMAIL_VERIFICATION;
import static com.mindreflect.security.AuthRoutes.VERIFY_EMAIL;

@RestController
class EmailVerificationController {
    private static final Logger LOG = LoggerFactory.getLogger(EmailVerificationController.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Semaphore deliverySlots = new Semaphore(4);
    private final EmailVerificationStore verifications;
    private final NotificationEmailProvider provider;
    private final AuthRateLimiter limiter;

    EmailVerificationController(EmailVerificationStore verifications, NotificationEmailProvider provider, AuthRateLimiter limiter) {
        this.verifications = verifications;
        this.provider = provider;
        this.limiter = limiter;
    }

    @GetMapping(EMAIL_VERIFICATION)
    ResponseEntity<Status> status(Principal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Status(verifications.verified(UUID.fromString(principal.getName())), provider.configured()));
    }

    @PostMapping(path = EMAIL_VERIFICATION, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> request(Principal principal, HttpServletRequest request) {
        limiter.check(AuthRateLimiter.Action.VERIFICATION_SEND, request.getRemoteAddr(), principal.getName());
        if (!provider.configured() || !deliverySlots.tryAcquire()) {
            throw new ApiRequestException(503, "VERIFICATION_UNAVAILABLE", "Email verification is temporarily unavailable.");
        }
        try {
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            var recipient = verifications.issue(UUID.fromString(principal.getName()), digest(token));
            if (recipient.isPresent() && !provider.sendVerification(recipient.orElseThrow(), UUID.randomUUID(), token)) {
                LOG.warn("Email verification delivery could not be confirmed");
                throw new ApiRequestException(503, "VERIFICATION_DELIVERY_FAILED",
                        "Delivery could not be confirmed. Check your inbox or request another link in a minute.", 60);
            }
            return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
        } finally {
            deliverySlots.release();
        }
    }

    @PostMapping(path = VERIFY_EMAIL, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> confirm(@Valid @RequestBody Confirmation body, HttpServletRequest request) {
        String digest = digest(body.token());
        limiter.check(AuthRateLimiter.Action.VERIFICATION_CONFIRM, request.getRemoteAddr(), digest);
        if (!verifications.confirm(digest)) {
            throw new ApiRequestException(400, "INVALID_VERIFICATION_LINK", "This verification link is invalid or expired.");
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }

    record Status(boolean verified, boolean available) { }

    record Confirmation(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token) {
        @Override public String toString() { return "EmailVerification[redacted]"; }
    }
}
