package com.creditsea.lending.auth.domain.method;

import com.creditsea.lending.auth.domain.AuthErrorCode;
import com.creditsea.lending.commons.error.ApiException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Looks up the {@link AuthMethod} bean for an {@code auth_type}. Every method bean registers itself. */
@Component
public class AuthMethodRegistry {

    private final Map<String, AuthMethod> methods;

    public AuthMethodRegistry(List<AuthMethod> methods) {
        this.methods = methods.stream().collect(Collectors.toUnmodifiableMap(
                m -> m.authType().toUpperCase(Locale.ROOT), Function.identity()));
    }

    public AuthMethod get(String authType) {
        AuthMethod method = authType == null ? null : methods.get(authType.toUpperCase(Locale.ROOT));
        if (method == null) {
            throw new ApiException(AuthErrorCode.AUTH_METHOD_NOT_SUPPORTED);
        }
        return method;
    }
}
