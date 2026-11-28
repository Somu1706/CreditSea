package com.creditsea.lending.customer.domain.model;

import com.creditsea.lending.commons.crypto.EncryptedLocalDateConverter;
import com.creditsea.lending.commons.crypto.EncryptedStringConverter;
import com.creditsea.lending.commons.id.Ids;
import com.creditsea.lending.commons.masking.Masking;
import com.creditsea.lending.customer.domain.CustomerStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;

/**
 * The borrower. PAN, date of birth and mobile are encrypted at rest by JPA converters; the PAN
 * blind index ({@code panHash}) enforces uniqueness and the masked copies serve reads.
 */
@Entity
@Table(name = "customers")
public class Customer {

    @Id
    private String id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private String userId;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Column(nullable = false)
    private String gender;

    @Column(nullable = false)
    private String email;

    @Convert(converter = EncryptedLocalDateConverter.class)
    @Column(name = "dob_enc", nullable = false)
    private LocalDate dateOfBirth;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "pan_enc", nullable = false)
    private String pan;

    @Column(name = "pan_hash", nullable = false)
    private String panHash;

    @Column(name = "pan_masked", nullable = false)
    private String panMasked;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "mobile_enc", nullable = false)
    private String mobile;

    @Column(name = "mobile_masked", nullable = false)
    private String mobileMasked;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false)
    private CustomerStatus status;

    @Column(name = "kyc_verified_at")
    private Instant kycVerifiedAt;

    @Column(name = "kyc_request_id")
    private String kycRequestId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected Customer() {
    }

    public static Customer register(String userId, String fullName, String gender, String email, LocalDate dateOfBirth,
                                    String pan, String panHash, String mobile) {
        Customer customer = new Customer();
        customer.id = Ids.newId();
        customer.userId = userId;
        customer.fullName = fullName;
        customer.gender = gender;
        customer.email = email;
        customer.dateOfBirth = dateOfBirth;
        customer.setPan(pan, panHash);
        customer.mobile = mobile;
        customer.mobileMasked = Masking.mobile(mobile);
        customer.status = CustomerStatus.REGISTERED;
        return customer;
    }

    public void changeEmail(String email) {
        this.email = email;
    }

    public void changeGender(String gender) {
        this.gender = gender;
    }

    public void changeFullName(String fullName) {
        this.fullName = fullName;
    }

    public void changeDateOfBirth(LocalDate dateOfBirth) {
        this.dateOfBirth = dateOfBirth;
    }

    public void changePan(String pan, String panHash) {
        setPan(pan, panHash);
    }

    /**
     * Marks the profile as changed. Called on every edit so the optimistic-lock version moves
     * exactly once, even when only an address (a separate table) changed: the ETag then always
     * describes the whole profile.
     */
    public void touch(Instant now) {
        this.updatedAt = now;
    }

    /** Applies a status change; the caller has already checked it is allowed. */
    public void moveTo(CustomerStatus target, String kycRequestId, Instant now) {
        this.status = target;
        if (target == CustomerStatus.KYC_VERIFIED) {
            this.kycVerifiedAt = now;
            this.kycRequestId = kycRequestId;
        }
    }

    private void setPan(String pan, String panHash) {
        this.pan = pan;
        this.panHash = panHash;
        this.panMasked = Masking.pan(pan);
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getFullName() {
        return fullName;
    }

    public String getGender() {
        return gender;
    }

    public String getEmail() {
        return email;
    }

    public LocalDate getDateOfBirth() {
        return dateOfBirth;
    }

    public String getPan() {
        return pan;
    }

    public String getPanHash() {
        return panHash;
    }

    public String getPanMasked() {
        return panMasked;
    }

    public String getMobileMasked() {
        return mobileMasked;
    }

    public CustomerStatus getStatus() {
        return status;
    }

    public Instant getKycVerifiedAt() {
        return kycVerifiedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }
}
