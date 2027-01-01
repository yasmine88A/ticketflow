package com.ticketflow.eventservice.repositories;

import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.Optional;

public interface EventRepository extends JpaRepository<Event, Long>, JpaSpecificationExecutor<Event> {
    Page<Event> findByNameContainingIgnoreCaseAndStatus(String name, EventStatus status, Pageable pageable);
    Optional<Event> findByIdAndStatus(Long id, EventStatus status);
    Page<Event> findByManagerSubject(String subject, Pageable pageable);
    Optional<Event> findByIdAndManagerSubject(Long id, String subject);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id")
    Optional<Event> findForUpdate(Long id);

    Optional<Event> findByDemoSeedKey(String demoSeedKey);
    Optional<Event> findFirstByNameOrderByIdAsc(String name);
}
