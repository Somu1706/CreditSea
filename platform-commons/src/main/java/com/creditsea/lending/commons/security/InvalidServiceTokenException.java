package com.creditsea.lending.commons.security;

import org.springframework.security.core.AuthenticationException;

/** The service token was missing, malformed, forged, expired or meant for another service. */
public class InvalidServiceTokenException extends AuthenticationException {

    public InvalidServiceTokenException(String message) {
        super(message);
    }
}
