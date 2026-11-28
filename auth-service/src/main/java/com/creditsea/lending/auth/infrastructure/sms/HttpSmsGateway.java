package com.creditsea.lending.auth.infrastructure.sms;

import com.creditsea.lending.auth.config.SmsClientProperties;
import com.creditsea.lending.commons.http.InternalClientFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Map;

/**
 * SMS provider over HTTP (the mock provider here). Not retried: sending an SMS is not idempotent
 * from the user's point of view, and the user can simply ask again after the cooldown.
 */
@Component
public class HttpSmsGateway implements SmsGateway {

    private final RestClient client;

    public HttpSmsGateway(ObjectProvider<RestClient.Builder> builder, SmsClientProperties properties) {
        this.client = builder.getIfAvailable(RestClient::builder)
                .baseUrl(properties.baseUrl())
                .requestFactory(InternalClientFactory.requestFactory(properties.connectTimeout(), properties.readTimeout()))
                .requestInterceptor(InternalClientFactory.requestIdPropagation())
                .defaultHeader("X-Api-Key", properties.apiKey())
                .build();
    }

    @Override
    public String send(String mobile, String message, String reference) {
        try {
            SendResponse response = client.post()
                    .uri("/v1/sms/send")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("to", mobile, "message", message, "reference", reference))
                    .retrieve()
                    .body(SendResponse.class);
            return response == null ? null : response.messageId();
        } catch (RestClientException e) {
            throw new SmsDeliveryException("SMS provider call failed: " + e.getClass().getSimpleName(), e);
        }
    }

    record SendResponse(String messageId, String status) {
    }
}
