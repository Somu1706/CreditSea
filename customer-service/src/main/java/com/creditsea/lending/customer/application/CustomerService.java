package com.creditsea.lending.customer.application;

import com.creditsea.lending.commons.crypto.BlindIndex;
import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.CommonErrorCode;
import com.creditsea.lending.commons.error.FieldViolation;
import com.creditsea.lending.commons.web.RequestIds;
import com.creditsea.lending.customer.application.CustomerDtos.AddressResponse;
import com.creditsea.lending.customer.application.CustomerDtos.CustomerResponse;
import com.creditsea.lending.customer.application.CustomerDtos.CustomerSummaryResponse;
import com.creditsea.lending.customer.application.CustomerDtos.KycProfileResponse;
import com.creditsea.lending.customer.application.CustomerDtos.RegisterCustomerRequest;
import com.creditsea.lending.customer.application.CustomerDtos.StatusHistoryResponse;
import com.creditsea.lending.customer.application.CustomerDtos.UpdateCustomerRequest;
import com.creditsea.lending.customer.domain.Pan;
import com.creditsea.lending.customer.domain.CustomerErrorCode;
import com.creditsea.lending.customer.domain.model.Customer;
import com.creditsea.lending.customer.domain.model.CustomerAddress;
import com.creditsea.lending.customer.domain.model.StatusHistory;
import com.creditsea.lending.customer.infrastructure.auth.AuthServiceClient;
import com.creditsea.lending.customer.infrastructure.persistence.CustomerAddressRepository;
import com.creditsea.lending.customer.infrastructure.persistence.CustomerRepository;
import com.creditsea.lending.customer.infrastructure.persistence.StatusHistoryRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Registration and profile management. */
@Service
public class CustomerService {

    static final String PAN_HASH_PURPOSE = "customer.pan";
    static final String REGISTER_SCOPE = "REGISTER_CUSTOMER";

    private final CustomerRepository customers;
    private final CustomerAddressRepository addresses;
    private final StatusHistoryRepository history;
    private final AuthServiceClient auth;
    private final IdempotencyService idempotency;
    private final BlindIndex blindIndex;
    private final TransactionTemplate tx;
    private final Clock clock;

    public CustomerService(CustomerRepository customers, CustomerAddressRepository addresses,
                           StatusHistoryRepository history, AuthServiceClient auth, IdempotencyService idempotency,
                           BlindIndex blindIndex, TransactionTemplate tx, Clock clock) {
        this.customers = customers;
        this.addresses = addresses;
        this.history = history;
        this.auth = auth;
        this.idempotency = idempotency;
        this.blindIndex = blindIndex;
        this.tx = tx;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- registration

    /**
     * Registers the user as a borrower. With an Idempotency-Key a retried request replays the first
     * response; without one, a second registration for the same user is a 409.
     */
    public IdempotencyService.Outcome<CustomerResponse> register(String userId, String idempotencyKey,
                                                                 RegisterCustomerRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return new IdempotencyService.Outcome<>(doRegister(userId, request), 201, false);
        }
        if (idempotencyKey.length() > 100) {
            throw new ApiException(CommonErrorCode.VALIDATION_FAILED, "Idempotency-Key is too long.",
                    List.of(new FieldViolation("Idempotency-Key", "must be at most 100 characters")), Map.of());
        }
        return idempotency.execute(REGISTER_SCOPE, userId, idempotencyKey, request, 201, CustomerResponse.class,
                () -> doRegister(userId, request));
    }

    private CustomerResponse doRegister(String userId, RegisterCustomerRequest request) {
        if (customers.existsByUserId(userId)) {
            throw new ApiException(CustomerErrorCode.CUSTOMER_ALREADY_EXISTS);
        }
        String pan = Pan.normalise(request.pan());
        String panHash = blindIndex.hash(PAN_HASH_PURPOSE, pan);
        if (customers.existsByPanHash(panHash)) {
            throw new ApiException(CustomerErrorCode.PAN_ALREADY_REGISTERED);
        }
        String mobile = auth.verifiedMobile(userId);   // outside the transaction: remote call

        try {
            return tx.execute(status -> {
                Customer customer = customers.saveAndFlush(Customer.register(userId, request.fullName().trim(),
                        request.gender().toUpperCase(Locale.ROOT), request.email().trim().toLowerCase(Locale.ROOT),
                        LocalDate.parse(request.dateOfBirth().trim()), pan, panHash, mobile));
                CustomerAddress current = addresses.save(CustomerAddress.create(customer.getId(), CustomerAddress.TYPE_CURRENT,
                        CustomerAddress.SOURCE_SELF_DECLARED, request.currentAddress().toData(), null));
                history.save(new StatusHistory(customer.getId(), null, customer.getStatus(), "customer:" + userId,
                        "REGISTERED", null, null, RequestIds.current(), clock.instant()));
                return CustomerMapper.toResponse(customer, List.of(current));
            });
        } catch (DataIntegrityViolationException race) {
            throw translateUniqueViolation(race);
        }
    }

    // ---------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public CustomerResponse get(String customerId) {
        Customer customer = find(customerId);
        return CustomerMapper.toResponse(customer, addresses.findByCustomerIdAndActiveTrueOrderByCreatedAtAsc(customerId));
    }

    @Transactional(readOnly = true)
    public CustomerSummaryResponse getByUser(String userId) {
        return customers.findByUserId(userId).map(CustomerMapper::toSummary)
                .orElseThrow(() -> new ApiException(CustomerErrorCode.CUSTOMER_NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public List<AddressResponse> addresses(String customerId, boolean includeInactive) {
        find(customerId);
        List<CustomerAddress> found = includeInactive
                ? addresses.findByCustomerIdOrderByCreatedAtAsc(customerId)
                : addresses.findByCustomerIdAndActiveTrueOrderByCreatedAtAsc(customerId);
        return found.stream().map(CustomerMapper::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public List<StatusHistoryResponse> statusHistory(String customerId) {
        find(customerId);
        return history.findByCustomerIdOrderByIdAsc(customerId).stream().map(CustomerMapper::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public KycProfileResponse kycProfile(String customerId) {
        Customer customer = find(customerId);
        return new KycProfileResponse(customer.getId(), customer.getFullName(), customer.getDateOfBirth(),
                customer.getGender(), customer.getPan());
    }

    // ---------------------------------------------------------------- update

    /**
     * Partial update guarded by optimistic locking: the client must send the version it read
     * ({@code If-Match}); if the profile changed since, nothing is written and 412 is returned.
     * Name, DOB and PAN cannot change once KYC has started or succeeded.
     */
    public CustomerResponse update(String customerId, Long expectedVersion, UpdateCustomerRequest request) {
        if (expectedVersion == null) {
            throw new ApiException(CommonErrorCode.PRECONDITION_REQUIRED);
        }
        try {
            return tx.execute(status -> applyUpdate(customerId, expectedVersion, request));
        } catch (ObjectOptimisticLockingFailureException concurrentEdit) {
            throw new ApiException(CommonErrorCode.VERSION_CONFLICT);
        } catch (DataIntegrityViolationException race) {
            throw translateUniqueViolation(race);
        }
    }

    private CustomerResponse applyUpdate(String customerId, long expectedVersion, UpdateCustomerRequest request) {
        Customer customer = customers.findById(customerId)
                .orElseThrow(() -> new ApiException(CustomerErrorCode.CUSTOMER_NOT_FOUND));
        if (!Objects.equals(customer.getVersion(), expectedVersion)) {
            throw ApiException.withProperties(CommonErrorCode.VERSION_CONFLICT, CommonErrorCode.VERSION_CONFLICT.defaultMessage(),
                    Map.of("currentVersion", customer.getVersion()));
        }

        String pan = Pan.normalise(request.pan());
        LocalDate dob = request.dateOfBirth() == null ? null : LocalDate.parse(request.dateOfBirth().trim());
        String fullName = request.fullName() == null ? null : request.fullName().trim();
        List<FieldViolation> locked = new ArrayList<>();
        if (!customer.getStatus().identityFieldsEditable()) {
            if (fullName != null && !fullName.equals(customer.getFullName())) {
                locked.add(new FieldViolation("fullName", "cannot change after KYC has started"));
            }
            if (dob != null && !dob.equals(customer.getDateOfBirth())) {
                locked.add(new FieldViolation("dateOfBirth", "cannot change after KYC has started"));
            }
            if (pan != null && !pan.equals(customer.getPan())) {
                locked.add(new FieldViolation("pan", "cannot change after KYC has started"));
            }
        }
        if (!locked.isEmpty()) {
            throw new ApiException(CustomerErrorCode.FIELD_LOCKED, CustomerErrorCode.FIELD_LOCKED.defaultMessage(), locked, Map.of());
        }

        if (fullName != null) {
            customer.changeFullName(fullName);
        }
        if (dob != null) {
            customer.changeDateOfBirth(dob);
        }
        if (pan != null && !pan.equals(customer.getPan())) {
            String panHash = blindIndex.hash(PAN_HASH_PURPOSE, pan);
            if (customers.existsByPanHash(panHash)) {
                throw new ApiException(CustomerErrorCode.PAN_ALREADY_REGISTERED);
            }
            customer.changePan(pan, panHash);
        }
        if (request.gender() != null) {
            customer.changeGender(request.gender().toUpperCase(Locale.ROOT));
        }
        if (request.email() != null) {
            customer.changeEmail(request.email().trim().toLowerCase(Locale.ROOT));
        }
        // All customer changes are made before the first flush, so the version moves exactly once
        // (and is checked against the one the client read).
        customer.touch(clock.instant());
        if (request.currentAddress() != null) {
            replaceActiveAddress(customer.getId(), CustomerAddress.TYPE_CURRENT, CustomerAddress.SOURCE_SELF_DECLARED,
                    request.currentAddress().toData(), null);
        }
        customers.flush();
        return CustomerMapper.toResponse(customer, addresses.findByCustomerIdAndActiveTrueOrderByCreatedAtAsc(customerId));
    }

    /**
     * Deactivates the active address of a type and inserts the new one. The deactivation is flushed
     * first: the database allows one active address per type, and Hibernate would otherwise run the
     * insert before the update.
     */
    void replaceActiveAddress(String customerId, String type, String source, CustomerAddress.AddressData data,
                              String kycRequestId) {
        addresses.findByCustomerIdAndAddressTypeAndActiveTrue(customerId, type).ifPresent(existing -> {
            existing.deactivate();
            addresses.saveAndFlush(existing);
        });
        addresses.saveAndFlush(CustomerAddress.create(customerId, type, source, data, kycRequestId));
    }

    private Customer find(String customerId) {
        return customers.findById(customerId).orElseThrow(() -> new ApiException(CustomerErrorCode.CUSTOMER_NOT_FOUND));
    }

    private static ApiException translateUniqueViolation(DataIntegrityViolationException e) {
        String message = String.valueOf(e.getMostSpecificCause().getMessage());
        if (message.contains("uk_customer_pan")) {
            return new ApiException(CustomerErrorCode.PAN_ALREADY_REGISTERED);
        }
        if (message.contains("uk_customer_user")) {
            return new ApiException(CustomerErrorCode.CUSTOMER_ALREADY_EXISTS);
        }
        throw e;
    }
}
