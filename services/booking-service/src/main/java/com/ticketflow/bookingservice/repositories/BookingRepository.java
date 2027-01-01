package com.ticketflow.bookingservice.repositories;

import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import com.ticketflow.bookingservice.entities.Booking;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;
import com.ticketflow.bookingservice.dto.CancellationState;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.Optional;

public interface BookingRepository extends JpaRepository<Booking, Long> {
    List<Booking> findByOwnerSubjectOrderByIdDesc(String ownerSubject);
    List<Booking> findTop10ByOwnerSubjectOrderByIdDesc(String ownerSubject);
    Optional<Booking> findByIdAndOwnerSubject(Long id, String ownerSubject);
    @Query("""
            select b from Booking b where b.id > :after and b.confirmedAt is not null
                and b.confirmedEventStart > :now and b.ownerSubject is not null
                and (b.cancellationState is null or b.cancellationState = :refused)
            order by b.id
            """)
    List<Booking> upcomingNotifications(long after, Instant now, CancellationState refused, Pageable page);
    Optional<Booking> findByOwnerSubjectAndIdempotencyKey(String ownerSubject, UUID idempotencyKey);
    List<Booking> findTop10ByOutcomeAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(Outcome outcome, Instant now);
    List<Booking> findTop10ByCheckoutRetryAtLessThanEqualOrderByCheckoutRetryAtAscIdAsc(Instant now);
    List<Booking> findTop10ByCancellationRetryAtLessThanEqualOrderByCancellationRetryAtAscIdAsc(Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> findForUpdate(Long id);
}
