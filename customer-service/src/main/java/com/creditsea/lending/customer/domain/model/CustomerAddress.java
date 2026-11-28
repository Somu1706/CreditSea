package com.creditsea.lending.customer.domain.model;

import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

/**
 * An address with its type (CURRENT, PERMANENT, KYC) and source (SELF_DECLARED, CKYC, ...).
 * Replaced addresses are deactivated, never deleted; the database allows one active address per type.
 */
@Entity
@Table(name = "customer_addresses")
public class CustomerAddress {

    public static final String TYPE_CURRENT = "CURRENT";
    public static final String TYPE_KYC = "KYC";
    public static final String SOURCE_SELF_DECLARED = "SELF_DECLARED";

    @Id
    private String id;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private String customerId;

    @Column(name = "address_type", nullable = false)
    private String addressType;

    @Column(nullable = false)
    private String source;

    @Column(nullable = false)
    private String line1;

    private String line2;

    @Column(nullable = false)
    private String city;

    private String district;

    @Column(nullable = false)
    private String state;

    @Column(nullable = false)
    private String pincode;

    @Column(nullable = false)
    private String country;

    @Column(name = "kyc_request_id")
    private String kycRequestId;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected CustomerAddress() {
    }

    public static CustomerAddress create(String customerId, String addressType, String source, AddressData data,
                                         String kycRequestId) {
        CustomerAddress address = new CustomerAddress();
        address.id = Ids.newId();
        address.customerId = customerId;
        address.addressType = addressType;
        address.source = source;
        address.line1 = data.line1();
        address.line2 = data.line2();
        address.city = data.city();
        address.district = data.district();
        address.state = data.state();
        address.pincode = data.pincode();
        address.country = "IN";
        address.kycRequestId = kycRequestId;
        address.active = true;
        return address;
    }

    public void deactivate() {
        this.active = false;
    }

    public String getId() {
        return id;
    }

    public String getAddressType() {
        return addressType;
    }

    public String getSource() {
        return source;
    }

    public String getLine1() {
        return line1;
    }

    public String getLine2() {
        return line2;
    }

    public String getCity() {
        return city;
    }

    public String getDistrict() {
        return district;
    }

    public String getState() {
        return state;
    }

    public String getPincode() {
        return pincode;
    }

    public String getCountry() {
        return country;
    }

    public String getKycRequestId() {
        return kycRequestId;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    /** Address fields, independent of where they came from. */
    public record AddressData(String line1, String line2, String city, String district, String state, String pincode) {
    }
}
