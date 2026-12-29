package com.ticketflow.gateway;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BusinessRoutes {
    // Explicit routes complement the TP configuration; no discovery locator exposure.
    @Bean
    RouteLocator explicitBusinessRouteLocator(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("events-v1-and-tp", r -> r.path("/api/events", "/api/events/**",
                                "/api/v1/events", "/api/v1/events/**")
                        .uri("lb://event-service"))
                .route("admin-events-v1", r -> r.path("/api/v1/admin/events", "/api/v1/admin/events/**")
                        .uri("lb://event-service"))
                .route("bookings-v1-and-tp", r -> r.path("/api/bookings", "/api/bookings/**",
                                "/api/v1/bookings", "/api/v1/bookings/**", "/api/v1/me/bookings")
                        .uri("lb://booking-service"))
                .route("payments-v1", r -> r.path("/api/v1/payments/**").uri("lb://payment-service"))
                .route("tickets-v1", r -> r.path("/api/v1/me/tickets", "/api/v1/me/tickets/**").uri("lb://ticket-service"))
                .route("notifications-v1", r -> r.path("/api/v1/me/notifications", "/api/v1/me/notification-preferences")
                        .uri("lb://notification-service"))
                .route("customers-tp", r -> r.path("/api/customers", "/api/customers/**", "/api/v1/me/profile")
                        .uri("lb://customer-service"))
                .build();
    }
}
