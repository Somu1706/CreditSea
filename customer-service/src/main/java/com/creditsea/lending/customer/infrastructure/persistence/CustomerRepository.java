package com.creditsea.lending.customer.infrastructure.persistence;

import com.creditsea.lending.customer.domain.model.Customer;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CustomerRepository extends JpaRepository<Customer, String> {

    Optional<Customer> findByUserId(String userId);

    boolean existsByUserId(String userId);

    boolean existsByPanHash(String panHash);

    /** Row lock for status changes from KYC, so they serialise with each other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Customer c where c.id = :id")
    Optional<Customer> findForStatusChange(@Param("id") String id);
}
