package com.ticketflow.bookingservice.messaging;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "ticketflow.kafka.enabled", havingValue = "true")
class OutboxScheduling {
    @Bean(destroyMethod = "shutdownNow", defaultCandidate = false)
    ScheduledExecutorService bookingOutboxScheduler() {
        return Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("booking-outbox").factory());
    }
}
