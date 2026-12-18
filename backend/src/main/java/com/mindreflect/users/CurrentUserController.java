package com.mindreflect.users;

import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

import com.mindreflect.web.ApiError;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.mindreflect.security.AuthRoutes.CURRENT_USER;

@RestController
class CurrentUserController {

    private final UserRepository users;

    CurrentUserController(UserRepository users) {
        this.users = users;
    }

    @GetMapping(CURRENT_USER)
    ResponseEntity<?> currentUser(Principal principal) {
        var account = users.findByIdAndActiveTrue(UUID.fromString(principal.getName()));
        if (account.isEmpty()) {
            return ResponseEntity.status(401).cacheControl(CacheControl.noStore())
                    .body(new ApiError(401, "AUTHENTICATION_REQUIRED", "Sign in to continue."));
        }
        User user = account.orElseThrow();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Profile(user.getId(), user.getName(), user.getEmail(), user.getRole(), user.getCreatedAt()));
    }

    private record Profile(UUID id, String name, String email, UserRole role, Instant createdAt) {
    }
}
