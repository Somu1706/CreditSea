package com.creditsea.lending.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/** Connection settings for the SMS provider (the mock in this project). */
@ConfigurationProperties("clients.sms")
public record SmsClientProperties(
        String baseUrl,
        String apiKey,
        @DefaultValue("1s") Duration connectTimeout,
        @DefaultValue("3s") Duration readTimeout) {
}
