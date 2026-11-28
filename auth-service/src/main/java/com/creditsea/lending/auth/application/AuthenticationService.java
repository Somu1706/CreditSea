package com.creditsea.lending.auth.application;

import com.creditsea.lending.auth.application.AuditService.AuditSubject;
import com.creditsea.lending.auth.application.IdentityService.LinkedIdentity;
import com.creditsea.lending.auth.application.SessionService.TokenPair;
import com.creditsea.lending.auth.domain.AuthErrorCode;
import com.creditsea.lending.auth.domain.method.AuthMethod;
import com.creditsea.lending.auth.domain.method.AuthMethodContext;
import com.creditsea.lending.auth.domain.method.AuthMethodRegistry;
import com.creditsea.lending.auth.domain.method.ClientContext;
import com.creditsea.lending.auth.domain.method.InitiateResult;
import com.creditsea.lending.auth.domain.method.VerificationResult;
import com.creditsea.lending.auth.domain.model.AuthAuditEvent.Type;
import com.creditsea.lending.auth.domain.model.AuthMethodConfig;
import com.creditsea.lending.auth.infrastructure.persistence.AuthMethodConfigRepository;
import com.creditsea.lending.commons.error.ApiException;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * The authentication flow shared by every method:
 * <ol>
 *     <li>resolve the method from {@code authType} and check it is enabled in configuration</li>
 *     <li>let the method start (send an OTP) or check its proof</li>
 *     <li>on success, find or create the user and identity, start a session, issue tokens</li>
 * </ol>
 * Nothing here is specific to OTPs or mobile numbers.
 */
@Service
public class AuthenticationService {

    private final AuthMethodRegistry registry;
    private final AuthMethodConfigRepository configs;
    private final IdentityService identities;
    private final SessionService sessions;
    private final AuditService audit;

    public AuthenticationService(AuthMethodRegistry registry, AuthMethodConfigRepository configs,
                                 IdentityService identities, SessionService sessions, AuditService audit) {
        this.registry = registry;
        this.configs = configs;
        this.identities = identities;
        this.sessions = sessions;
        this.audit = audit;
    }

    public Initiated initiate(String authType, Map<String, Object> payload, ClientContext client) {
        AuthMethod method = registry.get(authType);
        InitiateResult result = method.initiate(context(method, client), payload);
        return new Initiated(method.authType(), result);
    }

    public LoginResult verify(String authType, Map<String, Object> payload, ClientContext client) {
        AuthMethod method = registry.get(authType);
        VerificationResult result = method.verify(context(method, client), payload);
        if (result instanceof VerificationResult.Rejected rejected) {
            throw ApiException.withProperties(rejected.code(), rejected.code().defaultMessage(), rejected.properties());
        }
        VerificationResult.Verified verified = (VerificationResult.Verified) result;
        LinkedIdentity linked = identities.findOrCreate(verified);
        if (!linked.user().canSignIn()) {
            throw new ApiException(AuthErrorCode.ACCOUNT_DISABLED);
        }
        TokenPair tokens = sessions.start(linked.user().getId(), linked.identity().getId(), method.authType(), client);
        AuditSubject subject = new AuditSubject(method.authType(), linked.user().getId(), verified.valueHash(),
                tokens.sessionId(), null);
        if (linked.newUser()) {
            audit.record(Type.USER_CREATED, subject, null, client);
        }
        audit.record(Type.LOGIN_SUCCEEDED, subject, null, client);
        return new LoginResult(tokens, linked.newUser());
    }

    private AuthMethodContext context(AuthMethod method, ClientContext client) {
        AuthMethodConfig config = configs.findById(method.authType())
                .filter(AuthMethodConfig::isEnabled)
                .orElseThrow(() -> new ApiException(AuthErrorCode.AUTH_METHOD_NOT_SUPPORTED));
        return new AuthMethodContext(config, client);
    }

    public record Initiated(String authType, InitiateResult result) {
    }

    public record LoginResult(TokenPair tokens, boolean newUser) {
    }
}
