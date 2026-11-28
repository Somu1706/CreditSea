package com.creditsea.lending.kyc.application;

import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.web.RequestIds;
import com.creditsea.lending.kyc.application.workflow.KycWorkflow;
import com.creditsea.lending.kyc.application.workflow.KycWorkflowRegistry;
import com.creditsea.lending.kyc.domain.KycErrorCode;
import com.creditsea.lending.kyc.domain.model.KycCustomerStatus;
import com.creditsea.lending.kyc.domain.model.KycRequest;
import com.creditsea.lending.kyc.domain.model.KycRequestStep;
import com.creditsea.lending.kyc.domain.model.KycTypeConfig;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycCustomerStatusRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycRequestStepRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycTypeConfigRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycTypeRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRequestRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Starts a KYC attempt and returns at once (202): the attempt row, its planned steps, the
 * customer read model and the KYC_STARTED event are committed together, then the worker and the
 * outbox relay are nudged. The registry is never called on the request thread.
 */
@Service
public class KycInitiationService {

    private final KycTypeRepository types;
    private final KycTypeConfigRepository configs;
    private final KycRequestRepository requests;
    private final KycRequestStepRepository steps;
    private final KycCustomerStatusRepository statuses;
    private final KycWorkflowRegistry workflows;
    private final KycEvents events;
    private final KycJobRunner runner;
    private final OutboxRelay relay;
    private final TransactionTemplate tx;
    private final Clock clock;

    public KycInitiationService(KycTypeRepository types, KycTypeConfigRepository configs, KycRequestRepository requests,
                                KycRequestStepRepository steps, KycCustomerStatusRepository statuses,
                                KycWorkflowRegistry workflows, KycEvents events, KycJobRunner runner, OutboxRelay relay,
                                TransactionTemplate tx, Clock clock) {
        this.types = types;
        this.configs = configs;
        this.requests = requests;
        this.steps = steps;
        this.statuses = statuses;
        this.workflows = workflows;
        this.events = events;
        this.runner = runner;
        this.relay = relay;
        this.tx = tx;
        this.clock = clock;
    }

    public KycRequest initiate(String kycType, String customerId, String partnerCode, String requestedBy) {
        String type = kycType.toUpperCase(Locale.ROOT);
        KycWorkflow workflow = types.findById(type)
                .filter(t -> t.isEnabled())
                .flatMap(t -> workflows.find(type))
                .orElseThrow(() -> new ApiException(KycErrorCode.KYC_TYPE_NOT_SUPPORTED));
        List<KycTypeConfig> active = configs.findActive(type, partnerCode == null ? "DEFAULT" : partnerCode);
        if (active.isEmpty()) {
            throw new ApiException(KycErrorCode.KYC_TYPE_NOT_SUPPORTED);
        }
        KycTypeConfig config = active.getFirst();   // lender-specific config wins over DEFAULT

        try {
            return tx.execute(status -> {
                KycCustomerStatus customerStatus = statuses.findForUpdate(customerId)
                        .orElseGet(() -> new KycCustomerStatus(customerId));
                if (customerStatus.isVerified()) {
                    throw new ApiException(KycErrorCode.KYC_ALREADY_VERIFIED);
                }
                int attemptNo = requests.maxAttemptNo(customerId, type) + 1;
                KycRequest request = requests.saveAndFlush(KycRequest.start(customerId, config, attemptNo, requestedBy,
                        RequestIds.current(), clock.instant()));
                List<String> names = workflow.stepNames();
                for (int i = 0; i < names.size(); i++) {
                    steps.save(KycRequestStep.planned(request.getId(), names.get(i), i + 1));
                }
                customerStatus.attemptStarted(request.getId());
                statuses.save(customerStatus);
                events.kycStarted(customerId, request.getId(), type, RequestIds.current());
                afterCommit(() -> {
                    runner.trigger(request.getId());
                    relay.trigger();
                });
                return request;
            });
        } catch (DataIntegrityViolationException e) {
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("uk_request_one_in_flight")) {
                String inFlight = requests.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                        .filter(r -> !r.getStatus().isTerminal()).map(KycRequest::getId).findFirst().orElse(null);
                throw ApiException.withProperties(KycErrorCode.KYC_IN_PROGRESS, KycErrorCode.KYC_IN_PROGRESS.defaultMessage(),
                        inFlight == null ? Map.of() : Map.of("kycRequestId", inFlight));
            }
            throw e;
        }
    }

    private static void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
