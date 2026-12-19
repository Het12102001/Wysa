package com.mindreflect.preferences;

import java.security.Principal;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static com.mindreflect.security.AuthRoutes.PREFERENCES;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

@RestController
class PreferencesController {

    private final PreferencesService service;

    PreferencesController(PreferencesService service) {
        this.service = service;
    }

    @GetMapping(PREFERENCES)
    ResponseEntity<PreferencesValues> get(Principal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(UUID.fromString(principal.getName())));
    }

    @PutMapping(path = PREFERENCES, consumes = APPLICATION_JSON_VALUE)
    ResponseEntity<PreferencesValues> update(Principal principal, @RequestBody @Valid PreferencesValues request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.update(UUID.fromString(principal.getName()), request));
    }

    @PatchMapping(path = PREFERENCES, consumes = APPLICATION_JSON_VALUE)
    ResponseEntity<PreferencesValues> updateTimezone(Principal principal, @RequestBody @Valid Timezone request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.updateTimezone(UUID.fromString(principal.getName()), request.timezone()));
    }

    record Timezone(@NotBlank @Size(max = 64) String timezone) { }
}
