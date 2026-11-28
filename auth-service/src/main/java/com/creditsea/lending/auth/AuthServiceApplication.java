package com.creditsea.lending.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Auth Service: owns users, identities, credentials, OTP challenges, sessions, refresh tokens and
 * the JWT signing key. Authentication methods plug in through the {@code AuthMethod} strategy.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class AuthServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuthServiceApplication.class, args);
    }
}
