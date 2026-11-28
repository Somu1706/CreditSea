package com.creditsea.lending.auth.api.dev;

import com.creditsea.lending.auth.application.dev.DevSupportService;
import com.creditsea.lending.commons.security.InternalApi;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Test hooks for the Postman suite (expired OTP, expired access token). {@code dev} profile only;
 * no service lists itself as a caller, so only the evaluator superuser can reach it.
 */
@RestController
@Profile("dev")
@RequestMapping("/internal/dev/auth")
@InternalApi(callers = {})
public class DevSupportController {

    private final DevSupportService support;

    public DevSupportController(DevSupportService support) {
        this.support = support;
    }

    @PostMapping("/challenges/{challengeId}/expire")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void expireChallenge(@PathVariable String challengeId) {
        support.expireChallenge(challengeId);
    }

    @PostMapping("/tokens/expired")
    public Map<String, String> expiredToken(@Valid @RequestBody TokenRequest request) {
        return Map.of("accessToken", support.expiredCopyOf(request.accessToken()));
    }

    public record TokenRequest(@NotBlank String accessToken) {
    }
}
