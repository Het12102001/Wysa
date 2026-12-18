package com.mindreflect.auth.registration;

import com.mindreflect.users.User;
import com.mindreflect.users.UserPreferences;
import com.mindreflect.users.UserPreferencesRepository;
import com.mindreflect.users.UserRepository;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthService {

    private static final String EMAIL_UNIQUE_INDEX = "ux_users_lower_email";

    private final UserRepository users;
    private final UserPreferencesRepository preferences;
    private final PasswordEncoder passwordEncoder;

    AuthService(UserRepository users, UserPreferencesRepository preferences, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.preferences = preferences;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        if (users.existsByNormalizedEmail(request.email())) {
            throw new DuplicateEmailException();
        }

        String passwordHash = passwordEncoder.encode(request.password());
        User user = saveUser(new User(request.name(), request.email(), passwordHash));
        preferences.save(new UserPreferences(user));

        return new RegisterResponse(user.getId(), user.getName(), user.getEmail(), user.getRole(),
                "Registration successful");
    }

    private User saveUser(User user) {
        try {
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            for (Throwable cause = exception.getCause(); cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation
                        && EMAIL_UNIQUE_INDEX.equals(violation.getConstraintName())) {
                    throw new DuplicateEmailException();
                }
            }
            throw exception;
        }
    }
}
