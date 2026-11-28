package com.creditsea.lending.customer.api;

import com.creditsea.lending.commons.security.InternalApi;
import com.creditsea.lending.commons.security.ServiceAuthentication;
import com.creditsea.lending.customer.application.CustomerDtos.CustomerSummaryResponse;
import com.creditsea.lending.customer.application.CustomerDtos.KycProfileResponse;
import com.creditsea.lending.customer.application.CustomerDtos.StatusUpdateRequest;
import com.creditsea.lending.customer.application.CustomerService;
import com.creditsea.lending.customer.application.CustomerStatusService;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints only the KYC Service may call: the unmasked identity data it matches against the
 * registry, and the status changes it decides. Least privilege: the BFF cannot reach either.
 */
@RestController
@InternalApi(callers = "kyc-service")
public class CustomerKycController {

    private final CustomerService customers;
    private final CustomerStatusService statuses;

    public CustomerKycController(CustomerService customers, CustomerStatusService statuses) {
        this.customers = customers;
        this.statuses = statuses;
    }

    @GetMapping("/internal/customers/{customerId}/kyc-profile")
    public KycProfileResponse kycProfile(@PathVariable String customerId) {
        return customers.kycProfile(customerId);
    }

    @PutMapping("/internal/customers/{customerId}/status")
    public CustomerSummaryResponse updateStatus(@PathVariable String customerId,
                                                @Valid @RequestBody StatusUpdateRequest request,
                                                Authentication caller) {
        return statuses.apply(customerId, request, ((ServiceAuthentication) caller).caller());
    }
}
