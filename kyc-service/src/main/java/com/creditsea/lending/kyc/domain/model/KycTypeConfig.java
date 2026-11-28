package com.creditsea.lending.kyc.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Provider and thresholds for a KYC type (per lender), held as data. {@code params} is JSON. */
@Entity
@Table(name = "kyc_type_configs")
public class KycTypeConfig {

    @Id
    private String id;

    @Column(name = "kyc_type", nullable = false)
    private String kycType;

    @Column(name = "partner_code", nullable = false)
    private String partnerCode;

    @Column(name = "provider_code", nullable = false)
    private String providerCode;

    @Column(nullable = false, columnDefinition = "json")
    private String params;

    @Column(name = "config_version", nullable = false)
    private int configVersion;

    @Column(nullable = false)
    private boolean active;

    protected KycTypeConfig() {
    }

    public String getId() {
        return id;
    }

    public String getKycType() {
        return kycType;
    }

    public String getPartnerCode() {
        return partnerCode;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public String getParams() {
        return params;
    }

    public int getConfigVersion() {
        return configVersion;
    }
}
