package com.creditsea.lending.auth.api;

import com.creditsea.lending.auth.api.AuthDtos.IdentityResponse;
import com.creditsea.lending.auth.application.IdentityService;
import com.creditsea.lending.auth.domain.AuthErrorCode;
import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.security.InternalApi;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Verified identities of a user. Returns the real identity values, so only Customer Service may
 * call it: registration takes the mobile number from here, never from client input.
 */
@RestController
@InternalApi(callers = "customer-service")
public class UserIdentityController {

    private final IdentityService identities;

    public UserIdentityController(IdentityService identities) {
        this.identities = identities;
    }

    @GetMapping("/internal/auth/users/{userId}/identities")
    public List<IdentityResponse> identities(@PathVariable String userId) {
        if (!identities.userExists(userId)) {
            throw new ApiException(AuthErrorCode.USER_NOT_FOUND);
        }
        return identities.identitiesOf(userId).stream()
                .filter(identity -> identity.isActive() && identity.getVerifiedAt() != null)
                .map(identity -> new IdentityResponse(identity.getIdentityType(), identity.getValue(),
                        identity.getValueMasked(), identity.getVerifiedAt()))
                .toList();
    }
}
