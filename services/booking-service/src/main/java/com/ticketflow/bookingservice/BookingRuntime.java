package com.ticketflow.bookingservice;

import java.time.Clock;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.cloud.openfeign.CircuitBreakerNameResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
public class BookingRuntime {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    CircuitBreakerNameResolver inventoryCircuit() {
        return (client, target, method) -> target.type().getSimpleName() + method.getName();
    }

    @Bean
    HibernatePropertiesCustomizer validateBookingSchema() {
        return properties -> properties.put("hibernate.hbm2ddl.auto", "validate");
    }
}
