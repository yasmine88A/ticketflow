package com.ticketflow.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import java.util.List;

@Configuration
@EnableWebFluxSecurity
public class GatewaySecurity {
    @Bean
    ReactiveJwtDecoder jwtDecoder(
            @Value("${ticketflow.security.issuer:http://localhost:8180/realms/ticketflow}") String issuer,
            @Value("${ticketflow.security.jwk-set-uri:http://localhost:8180/realms/ticketflow/protocol/openid-connect/certs}") String jwks) {
        var decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwks).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains("ticketflow-api")),
                new JwtClaimValidator<String>("sub", sub -> sub != null && !sub.isBlank())));
        return decoder;
    }

    @Bean
    SecurityWebFilterChain security(ServerHttpSecurity http) {
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .authorizeExchange(auth -> auth
                        .pathMatchers(HttpMethod.OPTIONS, "/api/**").permitAll()
                        .pathMatchers("/actuator/health").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/events", "/api/events/*",
                                "/api/v1/events", "/api/v1/events/*",
                                "/api/v1/assistant/events", "/api/v1/assistant/events/*").permitAll()
                        .pathMatchers(HttpMethod.POST, "/api/v1/assistant/search", "/webhooks/telegram").permitAll()
                        .pathMatchers(HttpMethod.DELETE, "/api/v1/assistant/conversations/*").permitAll()
                        .pathMatchers("/api/**").authenticated()
                        .anyExchange().denyAll())
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> {}))
                .build();
    }
}
