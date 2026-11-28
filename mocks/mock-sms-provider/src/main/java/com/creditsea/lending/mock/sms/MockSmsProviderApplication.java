package com.creditsea.lending.mock.sms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Simulates an SMS gateway. In the {@code dev} profile it keeps delivered messages in memory and
 * exposes them for automated tests; that endpoint does not exist in any other profile.
 */
@SpringBootApplication
public class MockSmsProviderApplication {

    public static void main(String[] args) {
        SpringApplication.run(MockSmsProviderApplication.class, args);
    }
}
