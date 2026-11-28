package com.creditsea.lending.commons.autoconfigure;

import com.creditsea.lending.commons.security.InternalApiAuthorizationInterceptor;
import com.creditsea.lending.commons.security.ProblemResponseWriter;
import com.creditsea.lending.commons.security.ServiceAuthProperties;
import com.creditsea.lending.commons.security.ServiceAuthentication;
import com.creditsea.lending.commons.security.ServiceTokenAuthenticationFilter;
import com.creditsea.lending.commons.security.ServiceTokenAuthenticationProvider;
import com.creditsea.lending.commons.security.ServiceTokenSigner;
import com.creditsea.lending.commons.security.ServiceTokenVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;

/**
 * Service-to-service authentication for every internal service.
 *
 * <p>Spring Security authenticates the caller from {@code X-Service-Token}; the
 * {@link InternalApiAuthorizationInterceptor} then checks the caller against the endpoint's
 * {@code @InternalApi} list. Everything is stateless: no sessions, no cookies, no CSRF surface.
 *
 * <p>Ordered before Spring Boot's own security auto-configuration so the default
 * username/password setup never activates.
 */
@AutoConfiguration(beforeName = {
        "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
        "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration",
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration"
})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "platform.service-auth", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(ServiceAuthProperties.class)
public class PlatformSecurityAutoConfiguration {

    @Bean
    public ServiceTokenSigner serviceTokenSigner(ServiceAuthProperties properties, Clock clock) {
        return new ServiceTokenSigner(properties.serviceName(), properties.secret(), properties.tokenTtl(), clock);
    }

    @Bean
    public ServiceTokenVerifier serviceTokenVerifier(ServiceAuthProperties properties, Clock clock) {
        return new ServiceTokenVerifier(properties.serviceName(), properties.trustedCallers(),
                properties.clockSkew(), clock);
    }

    @Bean
    public ServiceTokenAuthenticationProvider serviceTokenAuthenticationProvider(ServiceTokenVerifier verifier) {
        return new ServiceTokenAuthenticationProvider(verifier);
    }

    @Bean
    public ProblemResponseWriter problemResponseWriter(ObjectProvider<JsonMapper> jsonMapper) {
        return new ProblemResponseWriter(jsonMapper.getIfAvailable(() -> JsonMapper.builder().build()));
    }

    @Bean
    public SecurityFilterChain serviceSecurityFilterChain(HttpSecurity http, ServiceAuthProperties properties,
                                                          ServiceTokenAuthenticationProvider provider,
                                                          ProblemResponseWriter problems) throws Exception {
        ServiceTokenAuthenticationFilter tokenFilter =
                new ServiceTokenAuthenticationFilter(new ProviderManager(provider), problems.entryPoint());

        http.csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(tokenFilter, AnonymousAuthenticationFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(problems.entryPoint())
                        .accessDeniedHandler(problems.accessDeniedHandler()))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(properties.publicPaths().toArray(String[]::new)).permitAll();
                    auth.requestMatchers(properties.protectedPaths().toArray(String[]::new))
                            .hasAuthority(ServiceAuthentication.AUTHORITY);
                    if (properties.denyUnmatched()) {
                        auth.anyRequest().denyAll();
                    } else {
                        auth.anyRequest().permitAll();
                    }
                });
        return http.build();
    }

    @Bean
    public WebMvcConfigurer internalApiAuthorizationConfigurer(ServiceAuthProperties properties) {
        InternalApiAuthorizationInterceptor interceptor = new InternalApiAuthorizationInterceptor(properties.superusers());
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                // Public paths (health, JWKS, API docs) are open to everyone, so a service token
                // presented there must not trigger per-caller authorization.
                registry.addInterceptor(interceptor).excludePathPatterns(properties.publicPaths());
            }
        };
    }
}
