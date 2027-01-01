package com.ticketflow.notification;

import static com.ticketflow.notification.DeliveryStore.Kind.CHANGE;
import static com.ticketflow.notification.DeliveryStore.Kind.REMINDER;
import static com.ticketflow.notification.DeliveryStore.Status.*;

import feign.FeignException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile({"demo", "notifications-live"})
class ScheduledNotifications {
    private static final Logger log = LoggerFactory.getLogger(ScheduledNotifications.class);
    private final BookingRecipientClient bookings;
    private final EventScheduleClient events;
    private final DeliveryStore store;
    private final NoticeChannel channel;
    private final TransactionTemplate transaction;
    private final String token;
    private final Duration reminderLead;
    private long cursor;

    ScheduledNotifications(BookingRecipientClient bookings, EventScheduleClient events, DeliveryStore store,
            NoticeChannel channel, TransactionTemplate transaction, @Value("${TICKETFLOW_NOTIFICATION_TOKEN:}") String token,
            @Value("${ticketflow.notification.reminder-lead:PT24H}") Duration reminderLead) {
        if (token.length() < 32 || reminderLead.isNegative() || reminderLead.isZero()) {
            throw new IllegalStateException("Identité interne et délai positif de rappel requis.");
        }
        this.bookings = bookings;
        this.events = events;
        this.store = store;
        this.channel = channel;
        this.transaction = transaction;
        this.token = token;
        this.reminderLead = reminderLead;
    }

    @Scheduled(fixedDelayString = "${ticketflow.notification.watch-ms:5000}")
    void collect() {
        try {
            var entries = bookings.upcoming(cursor, token);
            var schedules = new HashMap<Long, EventScheduleClient.Schedule>();
            for (var row : entries) {
                try {
                    var schedule = schedules.computeIfAbsent(row.eventId(), id -> events.schedule(id, token));
                    transaction.executeWithoutResult(ignored -> observe(row, schedule));
                } catch (FeignException | DuplicateKeyException retryLater) {
                    log.debug("Surveillance à reprendre pour la réservation {}.", row.bookingId());
                }
            }
            cursor = entries.size() < 25 ? 0 : entries.getLast().bookingId();
        } catch (FeignException unavailable) {
            log.debug("Service de réservation indisponible pour la surveillance.");
        }
    }

    private void observe(BookingRecipientClient.Upcoming booking, EventScheduleClient.Schedule schedule) {
        var existing = store.watch(booking.bookingId());
        var baseline = existing.orElse(new DeliveryStore.Watch("PUBLISHED", booking.startsAt(), booking.venue(), 0));
        Instant starts = schedule.startsAt() == null ? baseline.startsAt() : schedule.startsAt();
        boolean changed = !baseline.status().equals(schedule.status()) || !baseline.startsAt().equals(starts)
                || !Objects.equals(baseline.venue(), schedule.venue());
        var changes = events.changes(booking.eventId(), booking.confirmedAt().toString(), baseline.lastChangeId(), token);
        for (var entry : changes) {
            enqueue(booking, CHANGE, "event-" + entry.id(), changeMessage(entry.kind()), null);
        }
        long lastChange = changes.isEmpty() ? baseline.lastChangeId() : changes.getLast().id();
        if (changed && changes.isEmpty() && lastChange == 0) {
            enqueue(booking, CHANGE, "legacy-schedule", changeMessage(schedule.status()), null);
        }
        if (changed || lastChange != baseline.lastChangeId() || existing.isEmpty()) {
            store.observe(booking.bookingId(), new DeliveryStore.Watch(schedule.status(), starts, schedule.venue(), lastChange),
                    existing.isPresent());
        }
        Instant now = Instant.now();
        if ("PUBLISHED".equals(schedule.status()) && starts.isAfter(now) && !starts.isAfter(now.plus(reminderLead))) {
            enqueue(booking, REMINDER, starts.toString(), "Votre événement approche.", starts);
        }
    }

    private static String changeMessage(String kind) {
        return switch (kind) {
            case "CLOSED" -> "L’événement est fermé. Consultez votre réservation.";
            case "ARCHIVED" -> "L’événement a été archivé. Consultez votre réservation.";
            case "DRAFT" -> "L’événement a été retiré du catalogue.";
            case "PUBLISHED" -> "L’événement est de nouveau publié.";
            default -> "La date, le lieu ou les consignes de l’événement ont changé.";
        };
    }

    private void enqueue(BookingRecipientClient.Upcoming booking, DeliveryStore.Kind kind, String suffix, String message,
                         Instant expectedStart) {
        for (var target : DeliveryStore.Channel.values()) {
            if (store.enabled(booking.ownerSubject(), kind, target)) {
                store.enqueue(suffix, booking.bookingId(), booking.eventId(), booking.ownerSubject(), kind, target, message, expectedStart);
            }
        }
    }

    @Scheduled(fixedDelayString = "${ticketflow.notification.poll-ms:1000}")
    void deliver() {
        for (var id : store.due(Instant.now())) {
            transaction.executeWithoutResult(ignored -> store.lock(id, Instant.now()).ifPresent(job -> deliver(id, job)));
        }
    }

    private void deliver(UUID id, DeliveryStore.Job job) {
        if (!store.enabled(job.owner(), job.kind(), job.channel())) {
            store.finish(id, SKIPPED, job.attempts(), Instant.now());
            return;
        }
        try {
            var booking = bookings.recipient(job.bookingId(), token);
            boolean reminderStillValid = job.kind() != REMINDER || validReminder(job.eventId(), job.expectedStart());
            if (!booking.active() || !job.owner().equals(booking.ownerSubject()) || !reminderStillValid) {
                store.finish(id, SKIPPED, job.attempts(), Instant.now());
                return;
            }
            if (channel.deliver(id, job, store.address(job.owner()))) {
                store.finish(id, channel.simulated(job.channel()) ? SIMULATED : DELIVERED, job.attempts() + 1, Instant.now());
                return;
            }
        } catch (FeignException.NotFound absent) {
            store.finish(id, SKIPPED, job.attempts(), Instant.now());
            return;
        } catch (FeignException unavailable) {
            log.debug("Dépendance indisponible pour la livraison {}.", id);
        }
        int attempts = job.attempts() + 1;
        store.finish(id, attempts >= 3 ? FAILED : PENDING, attempts, Instant.now().plusSeconds(attempts * 2L));
        if (attempts >= 3) log.warn("Notification {} en échec après {} tentatives.", id, attempts);
    }

    private boolean validReminder(long eventId, Instant expectedStart) {
        var schedule = events.schedule(eventId, token);
        return "PUBLISHED".equals(schedule.status()) && Objects.equals(expectedStart, schedule.startsAt()) && schedule.startsAt() != null
                && schedule.startsAt().isAfter(Instant.now());
    }
}
