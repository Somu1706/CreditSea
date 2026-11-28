package com.creditsea.lending.customer.infrastructure.persistence;

import com.creditsea.lending.customer.domain.model.StatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface StatusHistoryRepository extends JpaRepository<StatusHistory, Long> {

    List<StatusHistory> findByCustomerIdOrderByIdAsc(String customerId);

    Optional<StatusHistory> findByEventId(String eventId);
}
