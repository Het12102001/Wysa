package com.mindreflect.auth.login;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

import com.mindreflect.auth.session.RefreshTokenService;
import com.mindreflect.auth.session.SessionIssue;
import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class LoginService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final RefreshTokenService sessions;
    private final String dummyHash;

    LoginService(UserRepository users, PasswordEncoder encoder, RefreshTokenService sessions) {
        this.users = users;
        this.encoder = encoder;
        this.sessions = sessions;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    Optional<SessionIssue> login(LoginRequest request) {
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(request.password())
                || request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new InvalidLoginPasswordException();
        }
        Optional<User> account = users.findByNormalizedEmail(request.email());
        String hash = account.map(User::getPasswordHash).orElse(dummyHash);
        boolean matches = encoder.matches(request.password(), hash);
        return matches ? account.filter(User::isActive).flatMap(sessions::open) : Optional.empty();
    }
}
