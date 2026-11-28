package com.creditsea.lending.kyc.infrastructure.customer;

import com.creditsea.lending.commons.http.InternalClientFactory;
import com.creditsea.lending.kyc.application.workflow.KycJob.CustomerIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Optional;

/** Calls Customer Service: reads identity data for matching, and delivers status changes. */
@Component
public class CustomerServiceClient {

    private static final Logger log = LoggerFactory.getLogger(CustomerServiceClient.class);

    private final RestClient client;

    public CustomerServiceClient(InternalClientFactory clients,
                                 @Value("${clients.customer-service.base-url}") String baseUrl,
                                 @Value("${clients.customer-service.connect-timeout:1s}") Duration connectTimeout,
                                 @Value("${clients.customer-service.read-timeout:2s}") Duration readTimeout) {
        this.client = clients.create(baseUrl, "customer-service", connectTimeout, readTimeout);
    }

    /**
     * The customer's identity data, or empty if the customer does not exist.
     *
     * @throws CustomerUnavailableException if Customer Service could not answer (worth retrying later)
     */
    public Optional<CustomerIdentity> identity(String customerId) {
        try {
            Profile profile = client.get().uri("/internal/customers/{id}/kyc-profile", customerId)
                    .retrieve().body(Profile.class);
            return Optional.ofNullable(profile).map(p -> new CustomerIdentity(p.customerId(), p.fullName(),
                    p.dateOfBirth(), p.gender(), p.pan()));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            throw new CustomerUnavailableException("Customer Service unavailable: " + e.getClass().getSimpleName());
        }
    }

    /** Delivers a status change. The event id makes redelivery safe on the other side. */
    public Delivery updateStatus(String customerId, StatusChange change) {
        try {
            client.put().uri("/internal/customers/{id}/status", customerId)
                    .contentType(MediaType.APPLICATION_JSON).body(change).retrieve().toBodilessEntity();
            return Delivery.DELIVERED;
        } catch (HttpServerErrorException e) {
            log.warn("Status delivery got {}", e.getStatusCode());
            return Delivery.RETRY;
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() == 429) {
                return Delivery.RETRY;
            }
            log.error("Status change permanently refused with {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            return Delivery.REFUSED;
        } catch (RestClientException e) {
            log.warn("Status delivery failed: {}", e.getClass().getSimpleName());
            return Delivery.RETRY;
        }
    }

    public enum Delivery { DELIVERED, RETRY, REFUSED }

    /** Body of {@code PUT /internal/customers/{id}/status}. */
    public record StatusChange(String targetStatus, String reason, String referenceId, String eventId,
                               String addressSource, Address kycAddress) {
    }

    public record Address(String line1, String line2, String city, String district, String state, String pincode) {
    }

    record Profile(String customerId, String fullName, LocalDate dateOfBirth, String gender, String pan) {
    }

    public static class CustomerUnavailableException extends RuntimeException {
        public CustomerUnavailableException(String message) {
            super(message);
        }
    }
}
