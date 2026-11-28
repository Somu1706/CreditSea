package com.creditsea.lending.customer.application;

import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.web.RequestIds;
import com.creditsea.lending.customer.application.CustomerDtos.CustomerSummaryResponse;
import com.creditsea.lending.customer.application.CustomerDtos.StatusUpdateRequest;
import com.creditsea.lending.customer.domain.CustomerErrorCode;
import com.creditsea.lending.customer.domain.CustomerStatus;
import com.creditsea.lending.customer.domain.model.Customer;
import com.creditsea.lending.customer.domain.model.CustomerAddress;
import com.creditsea.lending.customer.domain.model.StatusHistory;
import com.creditsea.lending.customer.infrastructure.persistence.CustomerRepository;
import com.creditsea.lending.customer.infrastructure.persistence.StatusHistoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;

/**
 * Applies status changes sent by the KYC Service (through its outbox). Delivery is at-least-once,
 * so each change carries an event id: a redelivered event is acknowledged without being applied
 * twice. Transitions are checked against {@link CustomerStatus}; a KYC-sourced address arrives with
 * the KYC_VERIFIED change and is stored in the same transaction.
 */
@Service
public class CustomerStatusService {

    private static final Logger log = LoggerFactory.getLogger(CustomerStatusService.class);

    private final CustomerRepository customers;
    private final StatusHistoryRepository history;
    private final CustomerService customerService;
    private final TransactionTemplate tx;
    private final Clock clock;

    public CustomerStatusService(CustomerRepository customers, StatusHistoryRepository history,
                                 CustomerService customerService, TransactionTemplate tx, Clock clock) {
        this.customers = customers;
        this.history = history;
        this.customerService = customerService;
        this.tx = tx;
        this.clock = clock;
    }

    public CustomerSummaryResponse apply(String customerId, StatusUpdateRequest request, String caller) {
        Optional<CustomerSummaryResponse> replay = alreadyApplied(customerId, request.eventId());
        if (replay.isPresent()) {
            return replay.get();
        }
        try {
            return tx.execute(status -> applyInTransaction(customerId, request, caller));
        } catch (DataIntegrityViolationException e) {
            // two deliveries of the same event raced; the other one won
            return alreadyApplied(customerId, request.eventId()).orElseThrow(() -> e);
        }
    }

    private CustomerSummaryResponse applyInTransaction(String customerId, StatusUpdateRequest request, String caller) {
        Customer customer = customers.findForStatusChange(customerId)
                .orElseThrow(() -> new ApiException(CustomerErrorCode.CUSTOMER_NOT_FOUND));
        CustomerStatus from = customer.getStatus();
        CustomerStatus to = CustomerStatus.valueOf(request.targetStatus());
        if (!from.canTransitionTo(to)) {
            log.warn("Rejected status change {} -> {} for event {}", from, to, request.eventId());
            throw ApiException.withProperties(CustomerErrorCode.INVALID_STATUS_TRANSITION,
                    "Cannot move from " + from + " to " + to + ".", Map.of("currentStatus", from.name()));
        }
        customer.moveTo(to, request.referenceId(), clock.instant());
        if (request.kycAddress() != null) {
            String source = request.addressSource() == null ? "KYC" : request.addressSource();
            customerService.replaceActiveAddress(customer.getId(), CustomerAddress.TYPE_KYC, source,
                    request.kycAddress().toData(), request.referenceId());
        }
        history.saveAndFlush(new StatusHistory(customer.getId(), from, to, "service:" + caller, request.reason(),
                request.referenceId(), request.eventId(), RequestIds.current(), clock.instant()));
        customers.flush();
        return CustomerMapper.toSummary(customer);
    }

    private Optional<CustomerSummaryResponse> alreadyApplied(String customerId, String eventId) {
        return history.findByEventId(eventId)
                .filter(entry -> entry.getCustomerId().equals(customerId))
                .flatMap(entry -> customers.findById(customerId))
                .map(CustomerMapper::toSummary);
    }
}
