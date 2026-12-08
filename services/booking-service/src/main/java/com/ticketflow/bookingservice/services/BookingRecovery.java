package com.ticketflow.bookingservice.services;

import java.time.Clock;
import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "ticketflow.booking.recovery.enabled", matchIfMissing = true)
public class BookingRecovery {
    private static final Logger LOG = LoggerFactory.getLogger(BookingRecovery.class);
    private final BookingRepository repository;
    private final BookingService service;
    private final Clock clock;

    public BookingRecovery(BookingRepository repository, BookingService service, Clock clock) {
        this.repository = repository;
        this.service = service;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${ticketflow.booking.recovery.interval-ms:3000}")
    public void recover() {
        for (Booking booking : repository.findTop10ByOutcomeAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(
                Outcome.PENDING, clock.instant())) {
            try {
                service.resolve(booking);
            } catch (RuntimeException error) {
                LOG.warn("Impossible de reprendre la réservation {}", booking.getId(), error);
            }
        }
    }
}
