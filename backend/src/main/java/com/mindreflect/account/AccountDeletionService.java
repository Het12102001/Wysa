package com.mindreflect.account;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import com.mindreflect.web.ApiRequestException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AccountDeletionService {

    private final UserRepository users;
    private final PasswordEncoder encoder;

    AccountDeletionService(UserRepository users, PasswordEncoder encoder) {
        this.users = users;
        this.encoder = encoder;
    }

    @Transactional
    public void delete(UUID userId, String password) {
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(password)
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiRequestException(Map.of("password", "Use a valid password of up to 72 UTF-8 bytes."));
        }
        User user = users.lockById(userId).filter(User::isActive).orElseThrow(ApiRequestException::authenticationRequired);
        if (!encoder.matches(password, user.getPasswordHash())) {
            throw new ApiRequestException(403, "INCORRECT_PASSWORD", "The current password is incorrect.");
        }
        users.delete(user);
        users.flush();
    }
}
