package com.creditsea.lending.auth.domain.otp;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/** Uniformly random numeric OTPs from a cryptographically secure source. */
@Component
public class OtpGenerator {

    private final SecureRandom random = new SecureRandom();

    public String generate(int length) {
        StringBuilder otp = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            otp.append(random.nextInt(10));
        }
        return otp.toString();
    }
}
