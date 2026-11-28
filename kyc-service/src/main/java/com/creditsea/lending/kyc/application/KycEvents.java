package com.creditsea.lending.kyc.application;

import com.creditsea.lending.kyc.domain.KycDecision;
import com.creditsea.lending.kyc.domain.model.OutboxEvent;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient.Address;
import com.creditsea.lending.kyc.infrastructure.persistence.OutboxEventRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;

/**
 * Writes outbox events. Always called inside the transaction that makes the change the event
 * describes, so the change and its notification are committed together or not at all.
 */
@Component
public class KycEvents {

    private final OutboxEventRepository outbox;
    private final JsonMapper json;
    private final Clock clock;

    public KycEvents(OutboxEventRepository outbox, JsonMapper json, Clock clock) {
        this.outbox = outbox;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void kycStarted(String customerId, String kycRequestId, String kycType, String requestId) {
        write(customerId, "KYC_STARTED", new Payload(kycRequestId, kycType, KycDecision.IN_PROGRESS.customerStatus(),
                "KYC_STARTED", null, null), requestId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void kycDecided(String customerId, String kycRequestId, String kycType, KycDecision decision, String reason,
                           Address kycAddress, String addressSource, String requestId) {
        String customerReason = decision == KycDecision.FAILED ? "KYC_TECHNICAL_FAILURE:" + reason : reason;
        write(customerId, "KYC_" + decision.name(), new Payload(kycRequestId, kycType, decision.customerStatus(),
                customerReason, kycAddress == null ? null : addressSource, kycAddress), requestId);
    }

    private void write(String customerId, String type, Payload payload, String requestId) {
        outbox.save(OutboxEvent.forCustomer(customerId, type, json.writeValueAsString(payload), requestId, clock.instant()));
    }

    /** Event body (stored encrypted: it can carry the KYC address). */
    public record Payload(String kycRequestId, String kycType, String targetStatus, String reason,
                          String addressSource, Address kycAddress) {

        public boolean isTerminal() {
            return !"KYC_PENDING".equals(targetStatus);
        }
    }
}
