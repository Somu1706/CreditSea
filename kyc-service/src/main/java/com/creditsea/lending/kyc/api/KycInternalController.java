package com.creditsea.lending.kyc.api;

import com.creditsea.lending.commons.security.InternalApi;
import com.creditsea.lending.kyc.application.KycDtos.CustomerKycStatusView;
import com.creditsea.lending.kyc.application.KycDtos.InitiateResponse;
import com.creditsea.lending.kyc.application.KycDtos.KycHistoryItem;
import com.creditsea.lending.kyc.application.KycDtos.KycRequestView;
import com.creditsea.lending.kyc.application.KycInitiationService;
import com.creditsea.lending.kyc.application.KycQueryService;
import com.creditsea.lending.kyc.domain.model.KycRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * KYC internal API used by the BFF. The customer id arrives in {@code X-Customer-Id}, which the
 * BFF resolves from the verified token, so a client cannot start or read another customer's KYC.
 */
@RestController
@RequestMapping("/internal/kyc")
@InternalApi(callers = "bff")
public class KycInternalController {

    private final KycInitiationService initiation;
    private final KycQueryService queries;

    public KycInternalController(KycInitiationService initiation, KycQueryService queries) {
        this.initiation = initiation;
        this.queries = queries;
    }

    /**
     * Starts a verification and returns immediately with 202 and the attempt id; the client polls
     * the status. {@code X-Partner-Code} selects a lender-specific configuration when one exists.
     */
    @PostMapping("/{type}/initiate")
    public ResponseEntity<InitiateResponse> initiate(@PathVariable String type,
                                                     @RequestHeader("X-Customer-Id") String customerId,
                                                     @RequestHeader(value = "X-Partner-Code", required = false) String partnerCode) {
        KycRequest request = initiation.initiate(type, customerId, partnerCode, "customer:" + customerId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new InitiateResponse(request.getId(), request.getKycType(),
                request.getStatus().name(), request.getAttemptNo(), request.getCreatedAt()));
    }

    @GetMapping("/customers/{customerId}/latest")
    public CustomerKycStatusView latest(@PathVariable String customerId) {
        return queries.latestForCustomer(customerId);
    }

    @GetMapping("/customers/{customerId}/requests")
    public List<KycHistoryItem> history(@PathVariable String customerId) {
        return queries.history(customerId);
    }

    @GetMapping("/requests/{requestId}")
    public KycRequestView request(@PathVariable String requestId) {
        return queries.request(requestId);
    }
}
