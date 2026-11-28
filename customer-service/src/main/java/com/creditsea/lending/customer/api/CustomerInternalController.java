package com.creditsea.lending.customer.api;

import com.creditsea.lending.commons.security.InternalApi;
import com.creditsea.lending.customer.application.CustomerDtos.AddressResponse;
import com.creditsea.lending.customer.application.CustomerDtos.CustomerResponse;
import com.creditsea.lending.customer.application.CustomerDtos.CustomerSummaryResponse;
import com.creditsea.lending.customer.application.CustomerDtos.RegisterCustomerRequest;
import com.creditsea.lending.customer.application.CustomerDtos.StatusHistoryResponse;
import com.creditsea.lending.customer.application.CustomerDtos.UpdateCustomerRequest;
import com.creditsea.lending.customer.application.CustomerService;
import com.creditsea.lending.customer.application.IdempotencyService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/**
 * Customer internal API used by the BFF. The user id arrives in {@code X-User-Id}, set by the BFF
 * from the verified access token, never from the request body.
 */
@RestController
@RequestMapping("/internal/customers")
@InternalApi(callers = "bff")
public class CustomerInternalController {

    private final CustomerService customers;

    public CustomerInternalController(CustomerService customers) {
        this.customers = customers;
    }

    @PostMapping
    public ResponseEntity<CustomerResponse> register(@RequestHeader("X-User-Id") String userId,
                                                     @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                                     @Valid @RequestBody RegisterCustomerRequest request) {
        IdempotencyService.Outcome<CustomerResponse> outcome = customers.register(userId, idempotencyKey, request);
        CustomerResponse body = outcome.response();
        return ResponseEntity.status(outcome.status())
                .location(URI.create("/internal/customers/" + body.customerId()))
                .eTag(ETags.of(body.version()))
                .header("Idempotent-Replayed", String.valueOf(outcome.replayed()))
                .body(body);
    }

    @GetMapping("/{customerId}")
    @InternalApi(callers = {"bff", "kyc-service"})
    public ResponseEntity<CustomerResponse> get(@PathVariable String customerId) {
        CustomerResponse body = customers.get(customerId);
        return ResponseEntity.ok().eTag(ETags.of(body.version())).body(body);
    }

    @GetMapping("/by-user/{userId}")
    public CustomerSummaryResponse byUser(@PathVariable String userId) {
        return customers.getByUser(userId);
    }

    @PatchMapping("/{customerId}")
    public ResponseEntity<CustomerResponse> update(@PathVariable String customerId,
                                                   @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                                   @Valid @RequestBody UpdateCustomerRequest request) {
        CustomerResponse body = customers.update(customerId, ETags.parseIfMatch(ifMatch), request);
        return ResponseEntity.ok().eTag(ETags.of(body.version())).body(body);
    }

    @GetMapping("/{customerId}/addresses")
    public List<AddressResponse> addresses(@PathVariable String customerId,
                                           @RequestParam(defaultValue = "false") boolean includeInactive) {
        return customers.addresses(customerId, includeInactive);
    }

    @GetMapping("/{customerId}/status-history")
    public List<StatusHistoryResponse> statusHistory(@PathVariable String customerId) {
        return customers.statusHistory(customerId);
    }
}
