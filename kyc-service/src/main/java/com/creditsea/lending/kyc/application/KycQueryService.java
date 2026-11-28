package com.creditsea.lending.kyc.application;

import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.kyc.application.KycDtos.CustomerKycStatusView;
import com.creditsea.lending.kyc.application.KycDtos.KycHistoryItem;
import com.creditsea.lending.kyc.application.KycDtos.KycRequestView;
import com.creditsea.lending.kyc.application.KycDtos.MatchView;
import com.creditsea.lending.kyc.application.KycDtos.StepView;
import com.creditsea.lending.kyc.domain.KycErrorCode;
import com.creditsea.lending.kyc.domain.model.KycCustomerStatus;
import com.creditsea.lending.kyc.domain.model.KycRequest;
import com.creditsea.lending.kyc.domain.model.KycResult;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycCustomerStatusRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycMatchResultRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycRequestStepRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycResultRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Read side: the status clients poll, single attempts, and a customer's history. */
@Service
@Transactional(readOnly = true)
public class KycQueryService {

    private final KycRequestRepository requests;
    private final KycRequestStepRepository steps;
    private final KycMatchResultRepository matches;
    private final KycResultRepository results;
    private final KycCustomerStatusRepository statuses;

    public KycQueryService(KycRequestRepository requests, KycRequestStepRepository steps, KycMatchResultRepository matches,
                           KycResultRepository results, KycCustomerStatusRepository statuses) {
        this.requests = requests;
        this.steps = steps;
        this.matches = matches;
        this.results = results;
        this.statuses = statuses;
    }

    public CustomerKycStatusView latestForCustomer(String customerId) {
        KycCustomerStatus status = statuses.findById(customerId)
                .orElseThrow(() -> new ApiException(KycErrorCode.KYC_NOT_FOUND));
        KycRequest latest = requests.findById(status.getLatestRequestId()).orElseThrow();
        return new CustomerKycStatusView(customerId, status.getEffectiveStatus(), status.getEffectiveRequestId(), view(latest));
    }

    public KycRequestView request(String requestId) {
        return requests.findById(requestId).map(this::view)
                .orElseThrow(() -> new ApiException(KycErrorCode.KYC_REQUEST_NOT_FOUND));
    }

    public List<KycHistoryItem> history(String customerId) {
        return requests.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(r -> new KycHistoryItem(r.getId(), r.getKycType(), r.getAttemptNo(), r.getStatus().name(),
                        r.getDecisionReason(), r.getCreatedAt(), r.getCompletedAt()))
                .toList();
    }

    private KycRequestView view(KycRequest request) {
        List<StepView> stepViews = steps.findByRequestIdOrderBySeqAsc(request.getId()).stream()
                .map(s -> new StepView(s.getStepName(), s.getStatus(), s.getAttempts(), s.getDurationMs(), s.getErrorCode()))
                .toList();
        List<MatchView> matchViews = matches.findByRequestIdOrderByAttributeAsc(request.getId()).stream()
                .map(m -> new MatchView(m.getAttribute(), m.getAlgorithm(), m.getScore(), m.getThreshold(), m.isPassed()))
                .toList();
        String reference = results.findById(request.getId()).map(KycResult::getReferenceNumberMasked).orElse(null);
        return new KycRequestView(request.getId(), request.getCustomerId(), request.getKycType(), request.getAttemptNo(),
                request.getStatus().name(), request.getDecisionReason(), reference, request.getCustomerNotifiedAt() != null,
                request.getCreatedAt(), request.getCompletedAt(), stepViews, matchViews);
    }
}
