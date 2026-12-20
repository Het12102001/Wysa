package com.mindreflect.consent;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mindreflect.preferences.PreferencesService;
import com.mindreflect.analytics.ProductAnalytics;
import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.mindreflect.consent.ConsentType.AI_PROCESSING;
import static com.mindreflect.consent.ConsentType.PRIVACY_POLICY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConsentServiceTest {

    @Test
    void skipsAnIdenticalSubmissionAndKeepsHistoricalGrantsOutOfTheEffectiveState() {
        var userId = UUID.randomUUID();
        var user = mock(User.class);
        var users = mock(UserRepository.class);
        var events = mock(ConsentEventRepository.class);
        var jdbc = mock(JdbcTemplate.class);
        var service = new ConsentService(users, events, mock(PreferencesService.class), jdbc,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), mock(ProductAnalytics.class));

        when(user.isActive()).thenReturn(true);
        when(users.lockById(userId)).thenReturn(Optional.of(user));
        when(events.findLatestByType(userId)).thenReturn(List.of(
                new ConsentEvent(userId, PRIVACY_POLICY, "1.0", true, Instant.EPOCH),
                new ConsentEvent(userId, AI_PROCESSING, "0.9", true, Instant.EPOCH)));

        assertThat(service.update(userId, new ConsentUpdate(PRIVACY_POLICY, true, "1.0"))
                .consents().get(PRIVACY_POLICY).granted()).isTrue();
        assertThat(service.allowsAiProcessing(userId)).isFalse();
        verify(events, never()).save(any());
    }
}
