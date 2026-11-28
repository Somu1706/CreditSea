package com.creditsea.lending.commons.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/**
 * Key material for field-level encryption, always supplied through environment variables.
 *
 * <pre>
 * platform.crypto.active-key-id=v1
 * platform.crypto.keys.v1=${CUSTOMER_ENC_KEY_V1}      # base64, 32 bytes
 * platform.crypto.blind-index-key=${CUSTOMER_BLIND_INDEX_KEY}
 * </pre>
 */
@ConfigurationProperties("platform.crypto")
public record CryptoProperties(String activeKeyId, Map<String, String> keys, String blindIndexKey) {

    public CryptoProperties {
        keys = keys == null ? Map.of() : Map.copyOf(keys);
    }
}
