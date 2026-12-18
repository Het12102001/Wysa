package com.mindreflect.chat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import com.mindreflect.web.ApiRequestException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatSafetyTest {

    @Test
    void distinguishesExplicitIntentFromDistressNegationAndReportedSpeech() {
        var safety = new ChatSafetyService();
        assertThat(safety.imminentRisk("I’m going to end my life tonight.")).isTrue();
        assertThat(safety.imminentRisk("I am not going to hurt myself. I need to talk.")).isFalse();
        assertThat(safety.imminentRisk("My friend said \"I am going to hurt myself\" yesterday.")).isFalse();
        assertThat(safety.imminentRisk("I feel overwhelmed by work.")).isFalse();
    }

    @Test
    void countsAttemptsAndBoundsAdmission() {
        var settings = new ChatProperties("", "http://127.0.0.1", "openai/gpt-oss-120b",
                1, 2, 128, 0.5, 2, 100, 4096, 2, 3, 1, 10);
        var limiter = new ChatCapacity(settings, Clock.fixed(Instant.parse("2026-12-18T12:00:00Z"), ZoneOffset.UTC));
        UUID user = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();
        limiter.countAttempt(user);
        limiter.countAttempt(user);
        assertThatThrownBy(() -> limiter.countAttempt(user)).isInstanceOfSatisfying(ApiRequestException.class, failure -> {
            assertThat(failure.error().status()).isEqualTo(429);
            assertThat(failure.retryAfterSeconds()).isEqualTo(60);
        });
        try (var ignored = limiter.claim(conversation)) {
            assertThatThrownBy(() -> limiter.claim(UUID.randomUUID())).isInstanceOfSatisfying(ApiRequestException.class,
                    failure -> assertThat(failure.error().status()).isEqualTo(429));
        }
        try (var ignored = limiter.claim(UUID.randomUUID())) {
            assertThat(ignored).isNotNull();
        }
    }
}
