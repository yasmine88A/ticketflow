package com.ticketflow.notification;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/me")
class NotificationController {
    private final NotificationStore store;

    NotificationController(NotificationStore store) {
        this.store = store;
    }

    @GetMapping("/notifications")
    List<NotificationStore.Notice> notifications(@AuthenticationPrincipal Jwt jwt) {
        return store.history(jwt.getSubject());
    }

    @GetMapping("/notification-preferences")
    Preferences preferences(@AuthenticationPrincipal Jwt jwt) {
        return new Preferences(store.confirmationsEnabled(jwt.getSubject()));
    }

    @PutMapping("/notification-preferences")
    Preferences savePreferences(@AuthenticationPrincipal Jwt jwt, @RequestBody Preferences preferences) {
        if (preferences.confirmationsEnabled() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Précisez confirmationsEnabled.");
        }
        store.updatePreferences(jwt.getSubject(), preferences.confirmationsEnabled());
        return preferences;
    }

    record Preferences(Boolean confirmationsEnabled) {}
}
