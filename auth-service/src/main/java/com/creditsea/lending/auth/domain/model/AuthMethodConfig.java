package com.creditsea.lending.auth.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Configuration row for one authentication method; {@code params} is the method's own JSON settings. */
@Entity
@Table(name = "auth_method_config")
public class AuthMethodConfig {

    @Id
    @Column(name = "auth_type")
    private String authType;

    @Column(name = "identity_type", nullable = false)
    private String identityType;

    @Column(nullable = false)
    private boolean enabled;

    @Column(nullable = false, columnDefinition = "json")
    private String params;

    protected AuthMethodConfig() {
    }

    public AuthMethodConfig(String authType, String identityType, boolean enabled, String params) {
        this.authType = authType;
        this.identityType = identityType;
        this.enabled = enabled;
        this.params = params;
    }

    public String getAuthType() {
        return authType;
    }

    public String getIdentityType() {
        return identityType;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getParams() {
        return params;
    }
}
