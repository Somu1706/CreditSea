package com.creditsea.lending.customer.infrastructure.persistence;

import com.creditsea.lending.customer.domain.model.IdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, String> {

    @Query("""
            select r from IdempotencyRecord r
            where r.scope = :scope and r.ownerId = :ownerId and r.idempotencyKey = :key""")
    Optional<IdempotencyRecord> find(@Param("scope") String scope, @Param("ownerId") String ownerId, @Param("key") String key);

    @Modifying
    @Query("delete from IdempotencyRecord r where r.expiresAt < :now")
    int deleteExpired(@Param("now") Instant now);
}
