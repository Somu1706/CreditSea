package com.creditsea.lending.commons.autoconfigure;

import com.creditsea.lending.commons.error.InternalApiExceptionHandler;
import com.creditsea.lending.commons.web.MdcTaskDecorator;
import com.creditsea.lending.commons.web.RequestIdFilter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.task.TaskDecorator;

import java.time.Clock;

/**
 * Correlation IDs, the shared error format and a UTC clock for every servlet service.
 *
 * <p>The BFF sets {@code platform.web.problem-handler.enabled=false} because it answers clients
 * with its own envelope rather than problem bodies.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class PlatformWebAutoConfiguration {

    @Bean
    public FilterRegistrationBean<RequestIdFilter> requestIdFilter() {
        FilterRegistrationBean<RequestIdFilter> registration = new FilterRegistrationBean<>(new RequestIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.addUrlPatterns("/*");
        return registration;
    }

    @Bean
    @ConditionalOnProperty(prefix = "platform.web.problem-handler", name = "enabled", matchIfMissing = true)
    public InternalApiExceptionHandler internalApiExceptionHandler() {
        return new InternalApiExceptionHandler();
    }

    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    public TaskDecorator mdcTaskDecorator() {
        return new MdcTaskDecorator();
    }
}
