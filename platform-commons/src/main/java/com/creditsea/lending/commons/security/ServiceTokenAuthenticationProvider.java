package com.creditsea.lending.commons.security;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;

/** Authenticates {@link ServiceAuthentication} requests by verifying the service token. */
public class ServiceTokenAuthenticationProvider implements AuthenticationProvider {

    private final ServiceTokenVerifier verifier;

    public ServiceTokenAuthenticationProvider(ServiceTokenVerifier verifier) {
        this.verifier = verifier;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        String token = (String) authentication.getCredentials();
        String caller = verifier.verify(token);
        return ServiceAuthentication.authenticated(caller);
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return ServiceAuthentication.class.isAssignableFrom(authentication);
    }
}
