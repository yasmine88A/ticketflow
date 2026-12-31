package com.ticketflow.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

@Configuration
public class BusinessRoutes {
    // Explicit routes complement the TP configuration; no discovery locator exposure.
    @Bean
    RouteLocator explicitBusinessRouteLocator(RouteLocatorBuilder builder,
            @Value("${ticketflow.gateway.assistant-url:http://127.0.0.1:8088}") String assistantUrl) {
        return builder.routes()
                .route("assistant-public-v1", r -> r.path("/api/v1/assistant/events", "/api/v1/assistant/events/*")
                        .and().method(HttpMethod.GET)
                        .filters(filters -> filters.removeRequestHeader(HttpHeaders.AUTHORIZATION))
                        .uri(assistantUrl))
                .route("assistant-search-v1", r -> r.path("/api/v1/assistant/search")
                        .and().method(HttpMethod.POST)
                        .filters(filters -> filters.removeRequestHeader(HttpHeaders.AUTHORIZATION)
                                .setRequestSize(org.springframework.util.unit.DataSize.ofKilobytes(4)))
                        .uri(assistantUrl))
                .route("assistant-clear-v1", r -> r.path("/api/v1/assistant/conversations/*")
                        .and().method(HttpMethod.DELETE)
                        .filters(filters -> filters.removeRequestHeader(HttpHeaders.AUTHORIZATION))
                        .uri(assistantUrl))
                .route("telegram-account-v1", r -> r.path("/api/v1/me/telegram", "/api/v1/me/telegram/link-code")
                        .uri(assistantUrl))
                .route("telegram-webhook", r -> r.path("/webhooks/telegram").and().method(HttpMethod.POST)
                        .filters(filters -> filters.removeRequestHeader(HttpHeaders.AUTHORIZATION)
                                .setRequestSize(org.springframework.util.unit.DataSize.ofKilobytes(16)))
                        .uri(assistantUrl))
                .route("events-v1-and-tp", r -> r.path("/api/events", "/api/events/**",
                                "/api/v1/events", "/api/v1/events/**")
                        .uri("lb://event-service"))
                .route("admin-events-v1", r -> r.path("/api/v1/admin/events", "/api/v1/admin/events/**")
                        .uri("lb://event-service"))
                .route("bookings-v1-and-tp", r -> r.path("/api/bookings", "/api/bookings/**",
                                "/api/v1/bookings", "/api/v1/bookings/**", "/api/v1/me/bookings")
                        .uri("lb://booking-service"))
                .route("booking-support", r -> r.path("/api/v1/support/bookings/*").and().method(HttpMethod.GET)
                        .uri("lb://booking-service"))
                .route("payments-v1", r -> r.path("/api/v1/payments/**").uri("lb://payment-service"))
                .route("tickets-v1", r -> r.path("/api/v1/me/tickets", "/api/v1/me/tickets/**").uri("lb://ticket-service"))
                .route("notifications-v1", r -> r.path("/api/v1/me/notifications", "/api/v1/me/notification-preferences")
                        .uri("lb://notification-service"))
                .route("customers-tp", r -> r.path("/api/customers", "/api/customers/**", "/api/v1/me/profile",
                                "/api/v1/me/profile/closure-request")
                        .uri("lb://customer-service"))
                .build();
    }
}
