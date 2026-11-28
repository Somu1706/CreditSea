package com.creditsea.lending.commons.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Reads {@code X-Service-Token}, authenticates it and stores the caller in the security context.
 * A request without the header passes through unauthenticated (protected paths then reject it);
 * a request with an invalid token is rejected immediately with 401.
 */
public class ServiceTokenAuthenticationFilter extends OncePerRequestFilter {

    public static final String MDC_CALLER = "caller";
    private static final Logger log = LoggerFactory.getLogger(ServiceTokenAuthenticationFilter.class);

    private final AuthenticationManager authenticationManager;
    private final AuthenticationEntryPoint entryPoint;

    public ServiceTokenAuthenticationFilter(AuthenticationManager authenticationManager,
                                            AuthenticationEntryPoint entryPoint) {
        this.authenticationManager = authenticationManager;
        this.entryPoint = entryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = request.getHeader(ServiceTokenSigner.HEADER);
        if (token == null || token.isBlank()) {
            chain.doFilter(request, response);
            return;
        }
        Authentication result;
        try {
            result = authenticationManager.authenticate(ServiceAuthentication.unauthenticated(token.trim()));
        } catch (AuthenticationException e) {
            log.warn("Rejected service token: {}", e.getMessage());
            SecurityContextHolder.clearContext();
            entryPoint.commence(request, response, e);
            return;
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(result);
        SecurityContextHolder.setContext(context);
        MDC.put(MDC_CALLER, ((ServiceAuthentication) result).caller());
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_CALLER);
        }
    }
}
