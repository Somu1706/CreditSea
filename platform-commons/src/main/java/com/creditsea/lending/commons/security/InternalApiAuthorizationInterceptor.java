package com.creditsea.lending.commons.security;

import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.CommonErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Arrays;
import java.util.Set;

/**
 * Enforces {@link InternalApi}: once Spring Security has established <em>who</em> is calling,
 * this decides whether that caller may use this particular endpoint.
 *
 * <p>Applies only to handlers reached with a service authentication; anything else (health,
 * the BFF's own public routes) is left alone.
 */
public class InternalApiAuthorizationInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(InternalApiAuthorizationInterceptor.class);

    private final Set<String> superusers;

    public InternalApiAuthorizationInterceptor(Set<String> superusers) {
        this.superusers = Set.copyOf(superusers);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof ServiceAuthentication service) || !service.isAuthenticated()) {
            return true;
        }
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        String caller = service.caller();
        if (superusers.contains(caller)) {
            return true;
        }
        InternalApi rule = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), InternalApi.class);
        if (rule == null) {
            rule = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), InternalApi.class);
        }
        if (rule == null) {
            log.warn("Denied {} to {}: endpoint has no @InternalApi declaration", caller, request.getRequestURI());
            throw new ApiException(CommonErrorCode.FORBIDDEN_CALLER);
        }
        if (Arrays.asList(rule.callers()).contains(caller)) {
            return true;
        }
        log.warn("Denied caller {} on {} {}", caller, request.getMethod(), request.getRequestURI());
        throw new ApiException(CommonErrorCode.FORBIDDEN_CALLER);
    }
}
