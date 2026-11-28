package com.creditsea.lending.customer.infrastructure.persistence;

import com.creditsea.lending.customer.domain.model.CustomerAddress;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CustomerAddressRepository extends JpaRepository<CustomerAddress, String> {

    List<CustomerAddress> findByCustomerIdAndActiveTrueOrderByCreatedAtAsc(String customerId);

    List<CustomerAddress> findByCustomerIdOrderByCreatedAtAsc(String customerId);

    Optional<CustomerAddress> findByCustomerIdAndAddressTypeAndActiveTrue(String customerId, String addressType);
}
