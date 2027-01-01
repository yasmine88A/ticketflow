package com.ticketflow.paymentservice;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
public class PaymentSimulator {
    private final Environment environment;

    public PaymentSimulator(Environment environment) {
        this.environment = environment;
    }

    public boolean enabled() {
        return environment.acceptsProfiles(Profiles.of("demo", "test"))
                && !environment.acceptsProfiles(Profiles.of("prod", "production"));
    }

    public PaymentStatus authorize(Scenario scenario) {
        return switch (scenario) {
            case SUCCESS -> PaymentStatus.PROCESSING;
            case FAILURE -> PaymentStatus.FAILED;
            case CANCELLED -> PaymentStatus.CANCELLED;
        };
    }

    public enum Scenario { SUCCESS, FAILURE, CANCELLED }
    public enum PaymentStatus { PROCESSING, SUCCEEDED, FAILED, CANCELLED, EXPIRED, REJECTED }
}
