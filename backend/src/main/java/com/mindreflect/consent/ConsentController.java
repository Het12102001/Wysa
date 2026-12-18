package com.mindreflect.consent;

import java.security.Principal;
import java.util.UUID;

import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static com.mindreflect.security.AuthRoutes.CONSENTS;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

@RestController
class ConsentController {

    private final ConsentService consent;

    ConsentController(ConsentService consent) {
        this.consent = consent;
    }

    @GetMapping(CONSENTS)
    ResponseEntity<ConsentStatus> get(Principal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(consent.status(UUID.fromString(principal.getName())));
    }

    @PostMapping(path = CONSENTS, consumes = APPLICATION_JSON_VALUE)
    ResponseEntity<ConsentStatus> update(Principal principal, @RequestBody @Valid ConsentUpdate request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(consent.update(UUID.fromString(principal.getName()), request));
    }
}
