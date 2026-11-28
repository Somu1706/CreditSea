package com.creditsea.lending.kyc.infrastructure.persistence;

import com.creditsea.lending.kyc.domain.model.OutboxEvent;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * The oldest pending event of each customer, if it is due. Taking only the head of each
     * customer's queue keeps delivery in order: KYC_STARTED always reaches Customer Service before
     * KYC_VERIFIED.
     */
    @Query("""
            select e.id from OutboxEvent e
            where e.status = 'PENDING' and e.nextAttemptAt <= :now
              and e.id = (select min(p.id) from OutboxEvent p where p.aggregateId = e.aggregateId and p.status = 'PENDING')
            order by e.id""")
    List<Long> findDeliverable(@Param("now") Instant now, Pageable page);

    /** Locks the event for delivery; another instance that already holds it is skipped, not waited for. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("select e from OutboxEvent e where e.id = :id and e.status = 'PENDING'")
    Optional<OutboxEvent> lockPending(@Param("id") Long id);
}
