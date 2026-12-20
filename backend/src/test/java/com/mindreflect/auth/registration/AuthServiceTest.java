package com.mindreflect.auth.registration;

import com.mindreflect.users.User;
import com.mindreflect.users.UserPreferencesRepository;
import com.mindreflect.users.UserRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository users;

    @Mock
    private UserPreferencesRepository preferences;

    @Mock
    private PasswordEncoder encoder;

    @InjectMocks
    private AuthService service;

    @Test
    void performsPasswordHashWorkForAnExistingAddress() {
        when(users.existsByNormalizedEmail("existing@example.test")).thenReturn(true);

        assertThatThrownBy(() -> service.register(new RegisterRequest("Synthetic User", " EXISTING@example.test ", "Example@123")))
                .isInstanceOf(DuplicateEmailException.class);
        verify(encoder).encode("Example@123");
        verifyNoInteractions(preferences);
    }

    @Test
    void doesNotConvertUnrelatedDatabaseErrorsToDuplicateEmail() {
        var failure = new DataIntegrityViolationException("Synthetic database error");
        when(encoder.encode("Example@123")).thenReturn("synthetic-hash");
        when(users.saveAndFlush(any(User.class))).thenThrow(failure);

        assertThatThrownBy(() -> service.register(new RegisterRequest("Synthetic User", "new@example.test", "Example@123")))
                .isSameAs(failure);
        verifyNoInteractions(preferences);
    }
}
