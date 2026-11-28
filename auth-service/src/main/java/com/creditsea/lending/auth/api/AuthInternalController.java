package com.creditsea.lending.auth.api;

import com.creditsea.lending.auth.api.AuthDtos.InitiateResponse;
import com.creditsea.lending.auth.api.AuthDtos.IntrospectRequest;
import com.creditsea.lending.auth.api.AuthDtos.IntrospectResponse;
import com.creditsea.lending.auth.api.AuthDtos.LogoutRequest;
import com.creditsea.lending.auth.api.AuthDtos.LogoutResponse;
import com.creditsea.lending.auth.api.AuthDtos.RefreshRequest;
import com.creditsea.lending.auth.api.AuthDtos.TokenResponse;
import com.creditsea.lending.auth.application.AuthenticationService;
import com.creditsea.lending.auth.application.SessionService;
import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.CommonErrorCode;
import com.creditsea.lending.commons.error.FieldViolation;
import com.creditsea.lending.commons.security.InternalApi;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.List;
import java.util.Map;

/**
 * Internal authentication API, called only by the BFF. Method-agnostic: {@code authType} in the
 * body selects the {@code AuthMethod}; the remaining fields are passed to it unchanged.
 */
@RestController
@RequestMapping("/internal/auth")
@InternalApi(callers = "bff")
public class AuthInternalController {

    private final AuthenticationService authentication;
    private final SessionService sessions;
    private final Clock clock;

    public AuthInternalController(AuthenticationService authentication, SessionService sessions, Clock clock) {
        this.authentication = authentication;
        this.sessions = sessions;
        this.clock = clock;
    }

    @PostMapping("/initiate")
    public InitiateResponse initiate(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        AuthenticationService.Initiated initiated =
                authentication.initiate(authType(body), body, ClientContextResolver.from(request));
        var result = initiated.result();
        return new InitiateResponse(result.challengeId(), initiated.authType(), result.maskedDestination(),
                AuthDtos.secondsUntil(clock.instant(), result.expiresAt()),
                result.resendAfterSeconds());
    }

    @PostMapping("/verify")
    public TokenResponse verify(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        AuthenticationService.LoginResult login =
                authentication.verify(authType(body), body, ClientContextResolver.from(request));
        return TokenResponse.from(login.tokens(), login.newUser(), clock);
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest body, HttpServletRequest request) {
        return TokenResponse.from(sessions.refresh(body.refreshToken(), ClientContextResolver.from(request)), null, clock);
    }

    @PostMapping("/logout")
    public LogoutResponse logout(@RequestHeader("X-User-Id") String userId,
                                 @RequestHeader("X-Session-Id") String sessionId,
                                 @RequestBody(required = false) LogoutRequest body,
                                 HttpServletRequest request) {
        boolean all = body != null && Boolean.TRUE.equals(body.allSessions());
        return new LogoutResponse(sessions.logout(userId, sessionId, all, ClientContextResolver.from(request)));
    }

    @PostMapping("/introspect")
    @ResponseStatus(HttpStatus.OK)
    public IntrospectResponse introspect(@Valid @RequestBody IntrospectRequest body) {
        return IntrospectResponse.from(sessions.introspect(body.token()));
    }

    private static String authType(Map<String, Object> body) {
        Object authType = body.get("authType");
        if (authType == null || authType.toString().isBlank()) {
            throw new ApiException(CommonErrorCode.VALIDATION_FAILED, CommonErrorCode.VALIDATION_FAILED.defaultMessage(),
                    List.of(new FieldViolation("authType", "is required")), Map.of());
        }
        return authType.toString();
    }
}
