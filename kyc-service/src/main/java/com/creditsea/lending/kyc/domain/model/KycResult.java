package com.creditsea.lending.kyc.domain.model;

import com.creditsea.lending.commons.crypto.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Outcome of an attempt: the provider reference and the identity data it returned (both encrypted). */
@Entity
@Table(name = "kyc_results")
public class KycResult {

    @Id
    @Column(name = "request_id")
    private String requestId;

    @Column(name = "kyc_type", nullable = false)
    private String kycType;

    @Column(nullable = false)
    private String decision;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "reference_number_enc")
    private String referenceNumber;

    @Column(name = "reference_number_masked")
    private String referenceNumberMasked;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "extracted_data_enc", columnDefinition = "mediumtext")
    private String extractedData;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected KycResult() {
    }

    public KycResult(String requestId, String kycType, String decision, String referenceNumber,
                     String referenceNumberMasked, String extractedData, Instant createdAt) {
        this.requestId = requestId;
        this.kycType = kycType;
        this.decision = decision;
        this.referenceNumber = referenceNumber;
        this.referenceNumberMasked = referenceNumberMasked;
        this.extractedData = extractedData;
        this.createdAt = createdAt;
    }

    public String getReferenceNumberMasked() {
        return referenceNumberMasked;
    }
}
