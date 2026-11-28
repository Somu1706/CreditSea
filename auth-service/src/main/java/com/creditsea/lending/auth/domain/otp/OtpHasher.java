package com.creditsea.lending.auth.domain.otp;

import com.creditsea.lending.auth.config.AuthProperties;
import com.creditsea.lending.commons.crypto.Hashing;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Hashes OTPs for storage: HMAC-SHA256 keyed with a server-side pepper, over the challenge id and
 * the code. A 6-digit OTP has only a million values, so a plain hash could be reversed instantly
 * by anyone who read the table; with the pepper (kept outside the database) it cannot. Binding the
 * challenge id means a hash cannot be replayed against another challenge.
 */
@Component
public class OtpHasher {

    private static final String ALGORITHM = "HmacSHA256";
    private final SecretKeySpec key;

    public OtpHasher(AuthProperties properties) {
        byte[] pepper = decode(properties.otpPepper());
        if (pepper.length < 32) {
            throw new IllegalStateException("auth.otp-pepper must be at least 32 bytes (base64)");
        }
        this.key = new SecretKeySpec(pepper, ALGORITHM);
    }

    public String hash(String challengeId, String otp) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal((challengeId + ":" + otp).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("OTP hashing failed", e);
        }
    }

    /** Constant-time comparison of a submitted OTP against the stored hash. */
    public boolean matches(String challengeId, String submittedOtp, String storedHash) {
        return Hashing.constantTimeEquals(hash(challengeId, submittedOtp), storedHash);
    }

    private static byte[] decode(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException("auth.otp-pepper is not configured");
        }
        return Base64.getDecoder().decode(base64.trim());
    }
}
