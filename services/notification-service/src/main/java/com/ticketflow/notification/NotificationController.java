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
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api/v1/me")
class NotificationController {
    private final NotificationStore store;
    private final DeliveryStore delivery;

    NotificationController(NotificationStore store, DeliveryStore delivery) {
        this.store = store;
        this.delivery = delivery;
    }

    @GetMapping("/notifications")
    List<NotificationStore.Notice> notifications(@AuthenticationPrincipal Jwt jwt) {
        return store.history(jwt.getSubject());
    }

    @GetMapping("/notification-preferences")
    Preferences preferences(@AuthenticationPrincipal Jwt jwt) {
        return new Preferences(store.confirmationsEnabled(jwt.getSubject()), delivery.preferences(jwt.getSubject()));
    }

    @PutMapping("/notification-preferences")
    @Transactional
    Preferences savePreferences(@AuthenticationPrincipal Jwt jwt, @RequestBody Preferences preferences) {
        if (preferences.confirmationsEnabled() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Précisez confirmationsEnabled.");
        }
        store.updatePreferences(jwt.getSubject(), preferences.confirmationsEnabled());
        if (preferences.channels() != null) {
            if (preferences.channels().size() > 6
                    || preferences.channels().stream().anyMatch(p -> p == null || p.kind() == null
                    || p.channel() == null || p.enabled() == null
                    || (p.kind() == DeliveryStore.Kind.CONFIRMATION && p.channel() == DeliveryStore.Channel.IN_APP))
                    || preferences.channels().stream().map(p -> List.of(p.kind(), p.channel())).distinct().count()
                    != preferences.channels().size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Préférences par canal invalides.");
            }
            String email = Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified")) ? jwt.getClaimAsString("email") : null;
            delivery.savePreferences(jwt.getSubject(), preferences.channels(), email != null && email.length() <= 320 ? email : null);
        }
        return preferences(jwt);
    }

    record Preferences(Boolean confirmationsEnabled, List<DeliveryStore.Preference> channels) {}
}
