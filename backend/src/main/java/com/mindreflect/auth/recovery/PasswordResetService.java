package com.mindreflect.auth.recovery;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.mindreflect.notifications.NotificationEmailProvider;
import com.mindreflect.web.ApiRequestException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class PasswordResetService {
    private static final Logger LOG = LoggerFactory.getLogger(PasswordResetService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final ThreadPoolExecutor deliveries = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), Thread.ofPlatform().name("password-reset-", 0).factory());
    private final PasswordResetRepository resets;
    private final NotificationEmailProvider emailProvider;

    PasswordResetService(PasswordResetRepository resets, NotificationEmailProvider emailProvider) {
        this.resets = resets;
        this.emailProvider = emailProvider;
    }

    void request(String email) {
        if (!emailProvider.configured()) throw unavailable();
        try {
            deliveries.execute(() -> deliver(email));
        } catch (RejectedExecutionException rejected) {
            throw unavailable();
        }
    }

    private void deliver(String email) {
        try {
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            resets.issue(email, digest(token)).ifPresent(recipient -> {
                if (!emailProvider.sendPasswordReset(recipient, UUID.randomUUID(), token)) {
                    LOG.warn("Password reset email delivery could not be confirmed");
                }
            });
        } catch (RuntimeException failure) {
            LOG.warn("Password reset request could not be processed");
        }
    }

    boolean confirm(String digest, String password) {
        return resets.reset(digest, password);
    }

    private ApiRequestException unavailable() {
        return new ApiRequestException(503, "PASSWORD_RESET_UNAVAILABLE", "Password reset is temporarily unavailable.");
    }

    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }

    @PreDestroy
    void stopDelivery() {
        deliveries.shutdownNow();
    }
}
