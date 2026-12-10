package com.ticketflow.customerservice.controllers;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/me/profile")
public class MyProfileController {
    private final JdbcClient sql;

    public MyProfileController(JdbcClient sql) {
        this.sql = sql;
    }

    @PutMapping
    public Profile initialize(@AuthenticationPrincipal Jwt jwt) {
        var subject = subject(jwt);
        if (find(subject).isEmpty()) {
            try {
                sql.sql("insert into customer_profiles (owner_subject,created_at) values (:subject,:now)")
                        .param("subject", subject).param("now", OffsetDateTime.now(ZoneOffset.UTC)).update();
            } catch (DuplicateKeyException alreadyCreated) {
                // Another request authenticated as the same subject has initialized the profile.
            }
        }
        return get(jwt);
    }

    @GetMapping
    public Profile get(@AuthenticationPrincipal Jwt jwt) {
        var created = find(subject(jwt)).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Profil introuvable."));
        return new Profile(jwt.getClaimAsString("given_name"), jwt.getClaimAsString("family_name"),
                jwt.getClaimAsString("email"), Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified")),
                created.toInstant());
    }

    private Optional<OffsetDateTime> find(String subject) {
        return sql.sql("select created_at from customer_profiles where owner_subject = :subject")
                .param("subject", subject).query((rs, row) -> rs.getObject(1, OffsetDateTime.class)).optional();
    }

    private static String subject(Jwt jwt) {
        var subject = jwt.getSubject();
        if (subject == null || subject.isBlank() || subject.length() > 255) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de compte invalide.");
        }
        return subject;
    }

    public record Profile(String firstName, String lastName, String email, boolean emailVerified, Instant createdAt) {}
}
