package com.ticketflow.bookingservice.services;

import com.ticketflow.bookingservice.repositories.BookingRepository;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "ticketflow.booking.recovery.enabled", matchIfMissing = true)
public class CheckoutRecovery {
    private static final Logger LOG = LoggerFactory.getLogger(CheckoutRecovery.class);
    private final BookingRepository bookings;
    private final CheckoutService checkout;
    private final CancellationService cancellation;
    private final Clock clock;

    public CheckoutRecovery(BookingRepository bookings, CheckoutService checkout, CancellationService cancellation, Clock clock) {
        this.bookings = bookings;
        this.checkout = checkout;
        this.cancellation = cancellation;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${ticketflow.booking.recovery.interval-ms:3000}")
    public void recover() {
        for (var booking : bookings.findTop10ByCheckoutRetryAtLessThanEqualOrderByCheckoutRetryAtAscIdAsc(clock.instant())) {
            try {
                checkout.recover(booking);
            } catch (RuntimeException failure) {
                LOG.warn("Reprise de confirmation ou de billetterie différée pour {}", booking.getId(), failure);
            }
        }
        for (var booking : bookings.findTop10ByCancellationRetryAtLessThanEqualOrderByCancellationRetryAtAscIdAsc(clock.instant())) {
            try {
                cancellation.advance(booking);
            } catch (RuntimeException failure) {
                LOG.warn("Reprise d’annulation différée pour {}", booking.getId(), failure);
            }
        }
    }
}
