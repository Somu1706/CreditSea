package com.creditsea.lending.kyc.infrastructure.persistence;

import com.creditsea.lending.kyc.domain.model.KycRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface KycRequestRepository extends JpaRepository<KycRequest, String> {

    List<KycRequest> findByCustomerIdOrderByCreatedAtDesc(String customerId);

    @Query("select coalesce(max(r.attemptNo), 0) from KycRequest r where r.customerId = :customerId and r.kycType = :kycType")
    int maxAttemptNo(@Param("customerId") String customerId, @Param("kycType") String kycType);

    /** Attempts that are due and not leased to a live worker. */
    @Query("""
            select r.id from KycRequest r
            where r.status = com.creditsea.lending.kyc.domain.KycDecision.IN_PROGRESS
              and r.nextRunAt <= :now and (r.lockedUntil is null or r.lockedUntil < :now)
            order by r.nextRunAt""")
    List<String> findDue(@Param("now") Instant now, Pageable page);

    /**
     * Claims an attempt for this worker (compare-and-set): succeeds for exactly one worker even
     * when several instances race, because only one UPDATE can match the unleased row.
     */
    @Modifying(clearAutomatically = true)
    @Query("""
            update KycRequest r set r.lockedBy = :worker, r.lockedUntil = :leaseUntil,
                   r.runAttempts = r.runAttempts + 1, r.startedAt = coalesce(r.startedAt, :now), r.version = r.version + 1
            where r.id = :id and r.status = com.creditsea.lending.kyc.domain.KycDecision.IN_PROGRESS
              and r.nextRunAt <= :now and (r.lockedUntil is null or r.lockedUntil < :now)""")
    int claim(@Param("id") String id, @Param("worker") String worker, @Param("now") Instant now,
              @Param("leaseUntil") Instant leaseUntil);

    @Modifying
    @Query("update KycRequest r set r.customerNotifiedAt = :now where r.id = :id and r.customerNotifiedAt is null")
    int markCustomerNotified(@Param("id") String id, @Param("now") Instant now);
}
