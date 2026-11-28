package com.creditsea.lending.auth.domain.model;

import com.creditsea.lending.commons.crypto.EncryptedStringConverter;
import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

/**
 * Something a user is known by (a mobile number today). The value is stored encrypted; lookups
 * use {@link #getValueHash()}, an HMAC blind index that is unique per identity type.
 */
@Entity
@Table(name = "auth_identities")
public class AuthIdentity {

    @Id
    private String id;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "identity_type", nullable = false)
    private String identityType;

    @Column(name = "value_hash", nullable = false)
    private String valueHash;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "value_enc", nullable = false)
    private String value;

    @Column(name = "value_masked", nullable = false)
    private String valueMasked;

    @Column(nullable = false)
    private String status;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected AuthIdentity() {
    }

    public static AuthIdentity verified(String userId, String identityType, String valueHash, String value,
                                        String valueMasked, Instant verifiedAt) {
        AuthIdentity identity = new AuthIdentity();
        identity.id = Ids.newId();
        identity.userId = userId;
        identity.identityType = identityType;
        identity.valueHash = valueHash;
        identity.value = value;
        identity.valueMasked = valueMasked;
        identity.status = "ACTIVE";
        identity.verifiedAt = verifiedAt;
        return identity;
    }

    public void markVerified(Instant when) {
        this.verifiedAt = when;
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getIdentityType() {
        return identityType;
    }

    public String getValueHash() {
        return valueHash;
    }

    public String getValue() {
        return value;
    }

    public String getValueMasked() {
        return valueMasked;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public boolean isActive() {
        return "ACTIVE".equals(status);
    }
}
