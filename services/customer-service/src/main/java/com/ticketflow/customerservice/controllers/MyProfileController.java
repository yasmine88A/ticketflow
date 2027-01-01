package com.ticketflow.customerservice.controllers;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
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
        var profile = find(subject(jwt)).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Profil introuvable."));
        return new Profile(profile.firstName() == null ? jwt.getClaimAsString("given_name") : profile.firstName(),
                profile.lastName() == null ? jwt.getClaimAsString("family_name") : profile.lastName(),
                jwt.getClaimAsString("email"), Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified")),
                profile.createdAt().toInstant(), profile.closureRequestedAt() == null ? null : profile.closureRequestedAt().toInstant());
    }

    @PatchMapping
    public Profile update(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody DisplayName details) {
        if (sql.sql("""
                update customer_profiles set display_first_name = :first, display_last_name = :last
                where owner_subject = :subject
                """).param("first", details.firstName().strip()).param("last", details.lastName().strip())
                .param("subject", subject(jwt)).update() == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Profil introuvable.");
        }
        return get(jwt);
    }

    @PutMapping("/closure-request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Profile requestClosure(@AuthenticationPrincipal Jwt jwt) {
        sql.sql("""
                update customer_profiles set closure_requested_at = :now
                where owner_subject = :subject and closure_requested_at is null
                """).param("now", OffsetDateTime.now(ZoneOffset.UTC)).param("subject", subject(jwt)).update();
        return get(jwt);
    }

    private Optional<StoredProfile> find(String subject) {
        return sql.sql("""
                select created_at, display_first_name, display_last_name, closure_requested_at
                from customer_profiles where owner_subject = :subject
                """).param("subject", subject).query((rs, row) -> new StoredProfile(rs.getObject(1, OffsetDateTime.class),
                        rs.getString(2), rs.getString(3), rs.getObject(4, OffsetDateTime.class))).optional();
    }

    private static String subject(Jwt jwt) {
        var subject = jwt.getSubject();
        if (subject == null || subject.isBlank() || subject.length() > 255) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de compte invalide.");
        }
        return subject;
    }

    private record StoredProfile(OffsetDateTime createdAt, String firstName, String lastName, OffsetDateTime closureRequestedAt) {}
    public record DisplayName(@NotBlank @Size(max = 80) String firstName, @NotBlank @Size(max = 80) String lastName) {}
    public record Profile(String firstName, String lastName, String email, boolean emailVerified, Instant createdAt,
                          Instant closureRequestedAt) {}
}
