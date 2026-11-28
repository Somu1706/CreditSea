package com.creditsea.lending.kyc.application;

import com.creditsea.lending.kyc.application.workflow.WorkflowOutcome;
import com.creditsea.lending.kyc.domain.model.KycCustomerStatus;
import com.creditsea.lending.kyc.domain.model.KycDocument;
import com.creditsea.lending.kyc.domain.model.KycMatchResult;
import com.creditsea.lending.kyc.domain.model.KycRequest;
import com.creditsea.lending.kyc.domain.model.KycResult;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient.Address;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycCustomerStatusRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycDocumentRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycMatchResultRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycResultRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRequestRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/**
 * Persists a decision in one transaction: the attempt's final status, the result and evidence
 * (match scores, documents, encrypted registry data), the per-customer read model, and the outbox
 * event for Customer Service. Either all of it is committed, or none.
 */
@Component
public class KycDecisionRecorder {

    private static final Logger log = LoggerFactory.getLogger(KycDecisionRecorder.class);

    private final KycRequestRepository requests;
    private final KycResultRepository results;
    private final KycMatchResultRepository matches;
    private final KycDocumentRepository documents;
    private final KycCustomerStatusRepository statuses;
    private final KycEvents events;
    private final Clock clock;

    public KycDecisionRecorder(KycRequestRepository requests, KycResultRepository results, KycMatchResultRepository matches,
                               KycDocumentRepository documents, KycCustomerStatusRepository statuses, KycEvents events,
                               Clock clock) {
        this.requests = requests;
        this.results = results;
        this.matches = matches;
        this.documents = documents;
        this.statuses = statuses;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public void record(String requestId, WorkflowOutcome outcome) {
        Instant now = clock.instant();
        KycRequest request = requests.findById(requestId).orElseThrow();
        if (request.getStatus().isTerminal()) {
            log.warn("Attempt already decided ({}); ignoring a second decision", request.getStatus());
            return;
        }
        request.decide(outcome.decision(), outcome.reason(), now);

        results.save(new KycResult(requestId, request.getKycType(), outcome.decision().name(), outcome.referenceNumber(),
                maskReference(outcome.referenceNumber()), outcome.extractedData(), now));
        outcome.matches().forEach(m -> matches.save(new KycMatchResult(requestId, m.attribute(), m.algorithm(),
                m.score(), m.threshold(), m.passed(), null, now)));
        outcome.documents().forEach(d -> documents.save(new KycDocument(requestId, d.docType(), d.storageRef(),
                d.mimeType(), now)));

        KycCustomerStatus status = statuses.findForUpdate(request.getCustomerId())
                .orElseGet(() -> new KycCustomerStatus(request.getCustomerId()));
        status.attemptDecided(requestId, outcome.decision(), now);
        statuses.save(status);

        WorkflowOutcome.Address a = outcome.kycAddress();
        events.kycDecided(request.getCustomerId(), requestId, request.getKycType(), outcome.decision(), outcome.reason(),
                a == null ? null : new Address(a.line1(), a.line2(), a.city(), a.district(), a.state(), a.pincode()),
                outcome.addressSource(), request.getRequestId());
        log.info("KYC attempt decided: {} ({})", outcome.decision(), outcome.reason());
    }

    @Transactional
    public void reschedule(String requestId, Instant when) {
        requests.findById(requestId).filter(r -> !r.getStatus().isTerminal()).ifPresent(r -> r.rescheduleAfter(when));
    }

    private static String maskReference(String reference) {
        return reference == null || reference.length() < 4 ? null : "XXXXXXXXXX" + reference.substring(reference.length() - 4);
    }
}
