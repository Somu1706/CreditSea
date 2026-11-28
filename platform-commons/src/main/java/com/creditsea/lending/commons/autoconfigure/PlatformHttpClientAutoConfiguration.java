package com.creditsea.lending.commons.autoconfigure;

import com.creditsea.lending.commons.http.InternalClientFactory;
import com.creditsea.lending.commons.security.ServiceTokenSigner;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestClient;

/** Exposes {@link InternalClientFactory} to services that call other internal services. */
@AutoConfiguration(after = PlatformSecurityAutoConfiguration.class)
@ConditionalOnBean(ServiceTokenSigner.class)
public class PlatformHttpClientAutoConfiguration {

    @Bean
    public InternalClientFactory internalClientFactory(ObjectProvider<RestClient.Builder> builder,
                                                       ServiceTokenSigner signer) {
        return new InternalClientFactory(builder.getIfAvailable(RestClient::builder), signer);
    }
}
