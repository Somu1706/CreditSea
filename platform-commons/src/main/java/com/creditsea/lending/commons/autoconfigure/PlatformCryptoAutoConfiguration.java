package com.creditsea.lending.commons.autoconfigure;

import com.creditsea.lending.commons.crypto.BlindIndex;
import com.creditsea.lending.commons.crypto.CryptoProperties;
import com.creditsea.lending.commons.crypto.FieldEncryptor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Field-level encryption beans, created only for services that configure
 * {@code platform.crypto.active-key-id}. Missing or malformed keys fail the application at startup.
 */
@AutoConfiguration
@EnableConfigurationProperties(CryptoProperties.class)
public class PlatformCryptoAutoConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "platform.crypto", name = "active-key-id")
    public FieldEncryptor fieldEncryptor(CryptoProperties properties) {
        return new FieldEncryptor(properties.keys(), properties.activeKeyId());
    }

    @Bean
    @ConditionalOnProperty(prefix = "platform.crypto", name = "blind-index-key")
    public BlindIndex blindIndex(CryptoProperties properties) {
        return new BlindIndex(properties.blindIndexKey());
    }
}
