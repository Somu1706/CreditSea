package com.creditsea.lending.commons.security;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

/**
 * Spring Security authentication for a calling service. Unauthenticated instances carry the raw
 * token; the provider turns them into authenticated ones carrying the caller's name.
 */
public final class ServiceAuthentication extends AbstractAuthenticationToken {

    public static final String AUTHORITY = "SERVICE";

    private final String caller;
    private final transient String token;

    private ServiceAuthentication(String caller, String token, boolean authenticated) {
        super(authenticated ? List.of(new SimpleGrantedAuthority(AUTHORITY)) : List.of());
        this.caller = caller;
        this.token = token;
        setAuthenticated(authenticated);
    }

    public static ServiceAuthentication unauthenticated(String token) {
        return new ServiceAuthentication(null, token, false);
    }

    public static ServiceAuthentication authenticated(String caller) {
        return new ServiceAuthentication(caller, null, true);
    }

    /** The calling service's name, e.g. {@code bff} or {@code kyc-service}. */
    public String caller() {
        return caller;
    }

    @Override
    public Object getCredentials() {
        return token;
    }

    @Override
    public Object getPrincipal() {
        return caller;
    }

    @Override
    public void eraseCredentials() {
        // The token is transient and never stored; nothing to erase beyond the default.
        super.eraseCredentials();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ServiceAuthentication that && super.equals(that)
                && java.util.Objects.equals(caller, that.caller);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(super.hashCode(), caller);
    }
}
