package com.ticketflow.eventservice;

import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.dto.TierInput;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.repositories.EventRepository;
import com.ticketflow.eventservice.services.InventoryService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Explicit local bootstrap, disabled unless requested by the startup script. */
@Component
@ConditionalOnProperty(name = "ticketflow.demo.seed", havingValue = "true")
public class DemoData implements ApplicationRunner {
    private final EventRepository repository;
    private final InventoryService inventory;
    private final Clock clock;

    public DemoData(EventRepository repository, InventoryService inventory, Clock clock) {
        this.repository = repository;
        this.inventory = inventory;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        seed("music", "DÉMO — Rencontres musicales");
        seed("stage", "DÉMO — Scène ouverte");
        seed("forum", "DÉMO — Forum des créateurs");
    }

    private void seed(String key, String name) {
        var event = repository.findByDemoSeedKey(key)
                .or(() -> repository.findFirstByNameOrderByIdAsc(name)).orElseGet(() -> {
            var newEvent = new Event(name);
            newEvent.setStatus(EventStatus.PUBLISHED);
            return newEvent;
        });
        event.markAsDemoSeed(key);
        repository.save(event);
        if (event.getStartsAt() == null && event.getCapacity() == null) {
            event.updateDetails(event.getName(), "Événement de démonstration TicketFlow.",
                    OffsetDateTime.now(clock).plusYears(1).withSecond(0).withNano(0),
                    "Salle de démonstration", "Démonstration", BigDecimal.valueOf(60), 200);
            inventory.replaceTiers(event.getId(), List.of(
                    new TierInput("Standard", BigDecimal.valueOf(60), BigDecimal.valueOf(180), BigDecimal.valueOf(6)),
                    new TierInput("Soutien", BigDecimal.valueOf(100), BigDecimal.valueOf(20), BigDecimal.valueOf(4))));
        }
    }
}
