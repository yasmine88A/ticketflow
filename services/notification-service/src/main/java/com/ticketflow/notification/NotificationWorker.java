package com.ticketflow.notification;

import feign.FeignException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import static com.ticketflow.notification.NotificationStore.Status.*;

@Component
@Profile({"demo", "notifications-live"})
class NotificationWorker {
    private static final Logger log = LoggerFactory.getLogger(NotificationWorker.class);
    private static final int MAX_ATTEMPTS = 3;

    private final NotificationStore store;
    private final DeliveryStore delivery;
    private final BookingRecipientClient bookings;
    private final TransactionTemplate transaction;
    private final String token;
    private final Path outageFile;

    NotificationWorker(NotificationStore store, DeliveryStore delivery, BookingRecipientClient bookings, TransactionTemplate transaction,
            @Value("${TICKETFLOW_NOTIFICATION_TOKEN:}") String token,
            @Value("${ticketflow.notification.demo-outage-file:}") String outageFile) {
        if (token.length() < 32) {
            throw new IllegalStateException("Identité interne Notification Service requise.");
        }
        this.store = store;
        this.delivery = delivery;
        this.bookings = bookings;
        this.transaction = transaction;
        this.token = token;
        this.outageFile = outageFile.isBlank() ? null : Path.of(outageFile);
    }

    @Scheduled(fixedDelayString = "${ticketflow.notification.poll-ms:1000}")
    void run() {
        for (UUID id : store.due(Instant.now())) {
            transaction.executeWithoutResult(ignored -> store.lock(id, Instant.now())
                    .ifPresent(job -> simulate(id, job)));
        }
    }

    private void simulate(UUID id, NotificationStore.Job job) {
        String owner = job.owner();
        if (owner == null) {
            try {
                var recipient = bookings.recipient(job.bookingId(), token);
                if (recipient == null || recipient.eventId() != job.eventId()
                        || recipient.ownerSubject() == null || recipient.ownerSubject().isBlank()) {
                    fail(id, job, null, "RECIPIENT_UNRESOLVED");
                    return;
                }
                owner = recipient.ownerSubject();
            } catch (FeignException unavailable) {
                fail(id, job, null, "RECIPIENT_UNRESOLVED");
                return;
            }
        }

        Instant now = Instant.now();
        if (delivery.enabled(owner, DeliveryStore.Kind.CONFIRMATION, DeliveryStore.Channel.EMAIL)) {
            delivery.enqueue("", job.bookingId(), job.eventId(), owner, DeliveryStore.Kind.CONFIRMATION,
                    DeliveryStore.Channel.EMAIL, "Votre réservation est confirmée.", null);
        }
        if (!store.confirmationsEnabled(owner)) {
            store.record(id, owner, SKIPPED, job.attempts(), now, now, null);
        } else if (outageFile != null && Files.exists(outageFile)) {
            fail(id, job, owner, "DEMO_CHANNEL_UNAVAILABLE");
        } else {
            store.record(id, owner, SIMULATED, job.attempts() + 1, now, now, null);
        }
    }

    private void fail(UUID id, NotificationStore.Job job, String owner, String failureCode) {
        int attempts = job.attempts() + 1;
        Instant now = Instant.now();
        if (attempts >= MAX_ATTEMPTS) {
            store.record(id, owner, FAILED, attempts, now, now, failureCode);
            log.warn("Notification {} en échec après {} tentatives ({})", id, attempts, failureCode);
        } else {
            store.record(id, owner, PENDING, attempts, now.plusSeconds(attempts * 2L), now, failureCode);
        }
    }
}
