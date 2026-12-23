package com.ticketflow.eventservice.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import java.util.Collection;
import java.util.List;
import java.util.Map;

@Configuration
public class ApiSecurity {
    @Bean
    JwtDecoder jwtDecoder(
            @Value("${ticketflow.security.issuer:http://localhost:8180/realms/ticketflow}") String issuer,
            @Value("${ticketflow.security.jwk-set-uri:http://localhost:8180/realms/ticketflow/protocol/openid-connect/certs}") String jwks) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwks).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains("ticketflow-api")),
                new JwtClaimValidator<String>("sub", sub -> sub != null && !sub.isBlank())));
        return decoder;
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http,
            @Value("${ticketflow.security.tp8-organizer-create:false}") boolean organizerCreate) throws Exception {
        String[] legacyCreateRoles = organizerCreate ? new String[]{"ADMIN", "ORGANIZER"} : new String[]{"ADMIN"};
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Map<String, Object> access = jwt.getClaimAsMap("realm_access");
            Object roles = access == null ? null : access.get("roles");
            if (!(roles instanceof Collection<?> values)) return List.of();
            return values.stream().filter(String.class::isInstance)
                    .<org.springframework.security.core.GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
        });
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.PUT, "/internal/inventory/holds/*",
                        "/internal/inventory/holds/*/confirmations/*",
                        "/internal/inventory/holds/*/cancellation", "/internal/inventory/holds/*/release").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.GET,
                        "/api/v1/admin/events", "/api/v1/admin/events/*/summary").hasAnyRole("ADMIN", "EVENT_MANAGER")
                .requestMatchers("/api/v1/admin/events", "/api/v1/admin/events/**").hasRole("ADMIN")
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/events", "/api/events/*", "/api/v1/events", "/api/v1/events/*").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/events").hasAnyRole(legacyCreateRoles)
                .requestMatchers("/api/events", "/api/events/**", "/api/v1/events", "/api/v1/events/**").hasRole("ADMIN")
                .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.jwtAuthenticationConverter(converter))
                        .authenticationEntryPoint((request, response, error) -> {
                            response.setStatus(401);
                            response.setHeader("WWW-Authenticate", "Bearer");
                            response.setContentType("application/problem+json;charset=UTF-8");
                            response.getWriter().write("{\"status\":401,\"title\":\"Connexion requise\",\"detail\":\"Connectez-vous avec une session valide.\"}");
                        }))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> {
                            response.setStatus(401);
                            response.setHeader("WWW-Authenticate", "Bearer");
                            response.setContentType("application/problem+json;charset=UTF-8");
                            response.getWriter().write("{\"status\":401,\"title\":\"Connexion requise\"}");
                        })
                        .accessDeniedHandler((request, response, error) -> {
                            response.setStatus(403);
                            response.setContentType("application/problem+json;charset=UTF-8");
                            response.getWriter().write("{\"status\":403,\"title\":\"Accès refusé\",\"detail\":\"Vos droits ne permettent pas cette action.\"}");
                        })).build();
    }
}
