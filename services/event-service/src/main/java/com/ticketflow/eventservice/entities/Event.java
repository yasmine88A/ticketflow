package com.ticketflow.eventservice.entities;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "events")
public class Event {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    @Column(length = 4000)
    private String description;

    private OffsetDateTime startsAt;
    private String venue;
    @Column(length = 100)
    private String city;

    @Column(length = 100)
    private String category;

    @Column(precision = 10, scale = 2)
    private BigDecimal priceMad;

    private Integer capacity;

    @Enumerated(EnumType.STRING)
    @Column(name = "publication_status", length = 16)
    private EventStatus status = EventStatus.DRAFT;

    @Column(unique = true)
    private String demoSeedKey;

    private String managerSubject;

    protected Event() {
    }

    public Event(String name) {
        this.name = name;
    }

    public void updateDetails(String name, String description, OffsetDateTime startsAt,
                              String venue, String category, BigDecimal priceMad, Integer capacity) {
        this.name = name;
        this.description = description;
        this.startsAt = startsAt;
        this.venue = venue;
        this.category = category;
        this.priceMad = priceMad;
        this.capacity = capacity;
    }

    public void setStatus(EventStatus status) {
        this.status = status;
    }

    public void markAsDemoSeed(String seedKey) {
        this.demoSeedKey = seedKey;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDescription() { return description; }
    public OffsetDateTime getStartsAt() { return startsAt; }
    public String getVenue() { return venue; }
    public String getCity() { return city; }
    public void setCity(String city) { this.city = city; }
    public String getCategory() { return category; }
    public BigDecimal getPriceMad() { return priceMad; }
    public Integer getCapacity() { return capacity; }
    public EventStatus getStatus() { return status; }
    public String getManagerSubject() { return managerSubject; }
    public void assignManager(String subject) { this.managerSubject = subject; }
}
