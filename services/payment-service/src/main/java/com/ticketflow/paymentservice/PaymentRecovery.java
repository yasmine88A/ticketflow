package com.ticketflow.paymentservice;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "ticketflow.payment.recovery.enabled", matchIfMissing = true)
public class PaymentRecovery {
    private static final Logger LOG = LoggerFactory.getLogger(PaymentRecovery.class);
    private final PaymentService payments;
    private final PaymentSimulator simulator;

    public PaymentRecovery(PaymentService payments, PaymentSimulator simulator) {
        this.payments = payments;
        this.simulator = simulator;
    }

    @Scheduled(fixedDelayString = "${ticketflow.payment.recovery.interval-ms:3000}")
    public void recover() {
        if (!simulator.enabled()) return;
        for (var attempt : payments.due()) {
            try {
                payments.settle(attempt);
            } catch (RuntimeException failure) {
                LOG.warn("Reprise du paiement différée pour {}", attempt.id(), failure);
            }
        }
    }
}
