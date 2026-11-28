package com.creditsea.lending.auth.domain.method.mobile;

import com.creditsea.lending.auth.application.AuditService;
import com.creditsea.lending.auth.application.AuditService.AuditSubject;
import com.creditsea.lending.auth.application.LockoutService;
import com.creditsea.lending.auth.domain.AuthErrorCode;
import com.creditsea.lending.auth.domain.method.AuthMethod;
import com.creditsea.lending.auth.domain.method.AuthMethodContext;
import com.creditsea.lending.auth.domain.method.InitiateResult;
import com.creditsea.lending.auth.domain.method.VerificationResult;
import com.creditsea.lending.auth.domain.method.VerificationResult.Rejected;
import com.creditsea.lending.auth.domain.model.AuthAuditEvent.Type;
import com.creditsea.lending.auth.domain.model.AuthChallenge;
import com.creditsea.lending.auth.domain.otp.OtpGenerator;
import com.creditsea.lending.auth.domain.otp.OtpHasher;
import com.creditsea.lending.auth.domain.otp.OtpPolicy;
import com.creditsea.lending.auth.infrastructure.persistence.AuthChallengeRepository;
import com.creditsea.lending.auth.infrastructure.redis.OtpCooldownStore;
import com.creditsea.lending.auth.infrastructure.sms.SmsGateway;
import com.creditsea.lending.commons.crypto.BlindIndex;
import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.CommonErrorCode;
import com.creditsea.lending.commons.error.FieldViolation;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/**
 * Six-digit OTP sent by SMS to an Indian mobile number.
 *
 * <p>Rules (values from {@code auth_method_config.params}): the OTP expires after 5 minutes,
 * allows 3 wrong guesses, cannot be re-requested within 30 seconds, and a new OTP invalidates the
 * previous one. Repeatedly exhausting OTPs locks the identity (see {@link LockoutService}).
 * Only an HMAC of the OTP is stored, and the OTP is never logged.
 */
@Component
public class MobileOtpAuthMethod implements AuthMethod {

    public static final String AUTH_TYPE = "MOBILE_OTP";
    public static final String IDENTITY_TYPE = "MOBILE";
    /** Blind-index purpose for mobile identities; shared with identity lookups. */
    public static final String HASH_PURPOSE = "auth.identity.MOBILE";

    private static final Pattern OTP_FORMAT = Pattern.compile("^[0-9]{4,10}$");

    private final AuthChallengeRepository challenges;
    private final OtpCooldownStore cooldowns;
    private final LockoutService lockouts;
    private final AuditService audit;
    private final OtpGenerator generator;
    private final OtpHasher hasher;
    private final SmsGateway sms;
    private final BlindIndex blindIndex;
    private final JsonMapper json;
    private final TransactionTemplate tx;
    private final Clock clock;

    public MobileOtpAuthMethod(AuthChallengeRepository challenges, OtpCooldownStore cooldowns, LockoutService lockouts,
                               AuditService audit, OtpGenerator generator, OtpHasher hasher, SmsGateway sms,
                               BlindIndex blindIndex, JsonMapper json, TransactionTemplate tx, Clock clock) {
        this.challenges = challenges;
        this.cooldowns = cooldowns;
        this.lockouts = lockouts;
        this.audit = audit;
        this.generator = generator;
        this.hasher = hasher;
        this.sms = sms;
        this.blindIndex = blindIndex;
        this.json = json;
        this.tx = tx;
        this.clock = clock;
    }

    @Override
    public String authType() {
        return AUTH_TYPE;
    }

    @Override
    public InitiateResult initiate(AuthMethodContext context, Map<String, Object> payload) {
        OtpPolicy policy = policy(context);
        MobileNumber mobile = requireMobile(payload);
        String identityHash = blindIndex.hash(HASH_PURPOSE, mobile.value());
        AuditSubject subject = AuditSubject.identity(AUTH_TYPE, identityHash, null);

        lockouts.lockedForSeconds(identityHash, AUTH_TYPE).ifPresent(seconds -> {
            audit.record(Type.LOGIN_BLOCKED_LOCKED, subject, "LOCKED_ON_SEND", context.client());
            throw ApiException.withProperties(AuthErrorCode.ACCOUNT_LOCKED, AuthErrorCode.ACCOUNT_LOCKED.defaultMessage(),
                    Map.of("retryAfterSeconds", seconds));
        });

        OptionalLong wait = cooldowns.tryAcquire(AUTH_TYPE, identityHash, policy.resendCooldown());
        if (wait.isPresent()) {
            audit.record(Type.OTP_RESEND_BLOCKED, subject, "COOLDOWN", context.client());
            throw ApiException.withProperties(AuthErrorCode.OTP_COOLDOWN, AuthErrorCode.OTP_COOLDOWN.defaultMessage(),
                    Map.of("retryAfterSeconds", wait.getAsLong()));
        }

        String otp = generator.generate(policy.otpLength());
        Instant now = clock.instant();
        String challengeId = AuthChallenge.newId();
        AuthChallenge challenge = AuthChallenge.create(challengeId, AUTH_TYPE, IDENTITY_TYPE, identityHash,
                hasher.hash(challengeId, otp), policy.maxAttempts(), now.plus(policy.ttl()),
                context.client().clientIp(), context.client().deviceId());

        tx.executeWithoutResult(status -> {
            challenges.supersedePending(identityHash, AUTH_TYPE, now);
            challenges.save(challenge);
        });

        String deliveryReference;
        try {
            deliveryReference = sms.send(mobile.value(), message(otp, policy), challengeId);
        } catch (SmsGateway.SmsDeliveryException e) {
            cooldowns.release(AUTH_TYPE, identityHash);
            audit.record(Type.OTP_SEND_FAILED, AuditSubject.identity(AUTH_TYPE, identityHash, challengeId),
                    "PROVIDER_ERROR", context.client());
            throw new ApiException(AuthErrorCode.SMS_DELIVERY_FAILED);
        }
        tx.executeWithoutResult(status -> challenges.findById(challengeId)
                .ifPresent(saved -> saved.setDeliveryReference(deliveryReference)));
        audit.record(Type.OTP_SENT, AuditSubject.identity(AUTH_TYPE, identityHash, challengeId), null, context.client());

        return new InitiateResult(challengeId, challenge.getExpiresAt(), (int) policy.resendCooldown().toSeconds(), mobile.masked());
    }

    @Override
    public VerificationResult verify(AuthMethodContext context, Map<String, Object> payload) {
        OtpPolicy policy = policy(context);
        MobileNumber mobile = requireMobile(payload);
        String challengeId = requireText(payload, "challengeId");
        String otp = requireText(payload, "otp");
        if (!OTP_FORMAT.matcher(otp).matches()) {
            throw validation("otp", "must be numeric");
        }
        String identityHash = blindIndex.hash(HASH_PURPOSE, mobile.value());

        var locked = lockouts.lockedForSeconds(identityHash, AUTH_TYPE);
        if (locked.isPresent()) {
            audit.record(Type.LOGIN_BLOCKED_LOCKED, AuditSubject.identity(AUTH_TYPE, identityHash, challengeId),
                    "LOCKED_ON_VERIFY", context.client());
            return new Rejected(AuthErrorCode.ACCOUNT_LOCKED, Map.of("retryAfterSeconds", locked.get()));
        }

        return tx.execute(status -> checkChallenge(context, policy, mobile, identityHash, challengeId, otp));
    }

    /** Runs inside one transaction holding a row lock on the challenge, so attempts are counted exactly. */
    private VerificationResult checkChallenge(AuthMethodContext context, OtpPolicy policy, MobileNumber mobile,
                                              String identityHash, String challengeId, String otp) {
        AuditSubject subject = AuditSubject.identity(AUTH_TYPE, identityHash, challengeId);
        AuthChallenge challenge = challenges.findByIdForUpdate(challengeId)
                .filter(c -> c.getIdentityHash().equals(identityHash) && c.getAuthType().equals(AUTH_TYPE))
                .orElse(null);
        if (challenge == null) {
            // Unknown id, or an id issued for another number: same answer, so ids cannot be probed.
            audit.record(Type.OTP_VERIFY_FAILED, subject, "UNKNOWN_CHALLENGE", context.client());
            return Rejected.of(AuthErrorCode.OTP_NOT_ACTIVE);
        }
        Instant now = clock.instant();
        switch (challenge.getStatus()) {
            case EXHAUSTED -> {
                return Rejected.of(AuthErrorCode.OTP_ATTEMPTS_EXHAUSTED);
            }
            case EXPIRED -> {
                return Rejected.of(AuthErrorCode.OTP_EXPIRED);
            }
            case VERIFIED, SUPERSEDED -> {
                audit.record(Type.OTP_VERIFY_FAILED, subject, "CHALLENGE_" + challenge.getStatus(), context.client());
                return Rejected.of(AuthErrorCode.OTP_NOT_ACTIVE);
            }
            case PENDING -> {
                // handled below
            }
        }
        if (challenge.isExpiredAt(now)) {
            challenge.expire();
            audit.record(Type.OTP_EXPIRED, subject, null, context.client());
            return Rejected.of(AuthErrorCode.OTP_EXPIRED);
        }
        if (hasher.matches(challengeId, otp, challenge.getSecretHash())) {
            challenge.markVerified(now);
            lockouts.reset(identityHash, AUTH_TYPE);
            return new VerificationResult.Verified(IDENTITY_TYPE, mobile.value(), identityHash, mobile.masked());
        }
        boolean exhausted = challenge.recordFailedAttempt();
        if (!exhausted) {
            audit.record(Type.OTP_VERIFY_FAILED, subject, "WRONG_OTP", context.client());
            return new Rejected(AuthErrorCode.OTP_INVALID, Map.of("remainingAttempts", challenge.remainingAttempts()));
        }
        audit.record(Type.OTP_ATTEMPTS_EXHAUSTED, subject, null, context.client());
        if (lockouts.recordExhaustedChallenge(identityHash, AUTH_TYPE, policy)) {
            audit.record(Type.ACCOUNT_LOCKED, subject, "REPEATED_EXHAUSTED_OTPS", context.client());
            return new Rejected(AuthErrorCode.ACCOUNT_LOCKED, Map.of("retryAfterSeconds", policy.lockoutDuration().toSeconds()));
        }
        return Rejected.of(AuthErrorCode.OTP_ATTEMPTS_EXHAUSTED);
    }

    private OtpPolicy policy(AuthMethodContext context) {
        return OtpPolicy.from(json.readTree(context.config().getParams()));
    }

    private static String message(String otp, OtpPolicy policy) {
        return "Your CreditSea login code is " + otp + ". It expires in " + policy.ttl().toMinutes()
                + " minutes. Do not share it with anyone.";
    }

    private static MobileNumber requireMobile(Map<String, Object> payload) {
        Object raw = payload.get("mobile");
        return MobileNumber.parse(raw == null ? null : raw.toString())
                .orElseThrow(() -> validation("mobile", "must be a valid 10-digit Indian mobile number"));
    }

    private static String requireText(Map<String, Object> payload, String field) {
        Object value = payload.get(field);
        if (value == null || value.toString().isBlank()) {
            throw validation(field, "is required");
        }
        return value.toString().trim();
    }

    private static ApiException validation(String field, String message) {
        return new ApiException(CommonErrorCode.VALIDATION_FAILED, CommonErrorCode.VALIDATION_FAILED.defaultMessage(),
                List.of(new FieldViolation(field, message)), Map.of());
    }
}
