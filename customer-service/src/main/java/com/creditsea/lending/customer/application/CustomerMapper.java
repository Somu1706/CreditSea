package com.creditsea.lending.customer.application;

import com.creditsea.lending.customer.application.CustomerDtos.AddressResponse;
import com.creditsea.lending.customer.application.CustomerDtos.CustomerResponse;
import com.creditsea.lending.customer.application.CustomerDtos.CustomerSummaryResponse;
import com.creditsea.lending.customer.application.CustomerDtos.StatusHistoryResponse;
import com.creditsea.lending.customer.domain.model.Customer;
import com.creditsea.lending.customer.domain.model.CustomerAddress;
import com.creditsea.lending.customer.domain.model.StatusHistory;

import java.util.List;

/** Entity to DTO mapping. PAN and mobile only ever leave in masked form. */
final class CustomerMapper {

    private CustomerMapper() {
    }

    static CustomerResponse toResponse(Customer customer, List<CustomerAddress> addresses) {
        return new CustomerResponse(customer.getId(), customer.getUserId(), customer.getFullName(),
                customer.getDateOfBirth(), customer.getGender(), customer.getEmail(), customer.getPanMasked(),
                customer.getMobileMasked(), customer.getStatus().name(), customer.getKycVerifiedAt(),
                addresses.stream().map(CustomerMapper::toResponse).toList(), customer.getVersion(),
                customer.getCreatedAt(), customer.getUpdatedAt());
    }

    static AddressResponse toResponse(CustomerAddress address) {
        return new AddressResponse(address.getId(), address.getAddressType(), address.getSource(), address.getLine1(),
                address.getLine2(), address.getCity(), address.getDistrict(), address.getState(), address.getPincode(),
                address.getCountry(), address.getKycRequestId(), address.isActive(), address.getCreatedAt());
    }

    static CustomerSummaryResponse toSummary(Customer customer) {
        return new CustomerSummaryResponse(customer.getId(), customer.getUserId(), customer.getStatus().name(),
                customer.getVersion());
    }

    static StatusHistoryResponse toResponse(StatusHistory history) {
        return new StatusHistoryResponse(history.getFromStatus() == null ? null : history.getFromStatus().name(),
                history.getToStatus().name(), history.getChangedBy(), history.getReason(), history.getReferenceId(),
                history.getChangedAt());
    }
}
