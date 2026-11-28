package com.creditsea.lending.kyc.infrastructure.provider;

import com.creditsea.lending.commons.http.InternalClientFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;

/**
 * HTTP client for the CERSAI CKYC registry (the mock here). Every failure is classified as
 * TIMEOUT, UNAVAILABLE (5xx, unreachable) or REJECTED (4xx), which drives retries and the circuit
 * breaker. Never logs request or response bodies: they carry PAN and date of birth.
 */
@Component
public class CersaiClient {

    private final RestClient client;
    private final JsonMapper json;

    public CersaiClient(ObjectProvider<RestClient.Builder> builder, JsonMapper json,
                        @Value("${clients.cersai.base-url}") String baseUrl,
                        @Value("${clients.cersai.api-key}") String apiKey,
                        @Value("${clients.cersai.connect-timeout:1s}") Duration connectTimeout,
                        @Value("${clients.cersai.read-timeout:3s}") Duration readTimeout) {
        this.json = json;
        this.client = builder.getIfAvailable(RestClient::builder)
                .baseUrl(baseUrl)
                .requestFactory(InternalClientFactory.requestFactory(connectTimeout, readTimeout))
                .requestInterceptor(InternalClientFactory.requestIdPropagation())
                .defaultHeader("X-Api-Key", apiKey)
                .build();
    }

    public ProviderResponse search(String pan, LocalDate dateOfBirth) {
        return post("/cersai/v1/search", Map.of("pan", pan, "dateOfBirth", dateOfBirth.toString()));
    }

    public ProviderResponse download(String ckycNumber, LocalDate dateOfBirth) {
        return post("/cersai/v1/download", Map.of("ckycNumber", ckycNumber, "dateOfBirth", dateOfBirth.toString()));
    }

    private ProviderResponse post(String path, Map<String, String> body) {
        long started = System.nanoTime();
        try {
            return client.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        String raw = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        long latency = elapsedMs(started);
                        if (status >= 500) {
                            throw new ProviderException(ProviderException.Kind.UNAVAILABLE, status, raw, latency, "Registry returned " + status);
                        }
                        if (status >= 400) {
                            throw new ProviderException(ProviderException.Kind.REJECTED, status, raw, latency, "Registry returned " + status);
                        }
                        return new ProviderResponse(status, json.readTree(raw), raw, latency);
                    });
        } catch (ProviderException e) {
            throw e;
        } catch (ResourceAccessException e) {
            boolean timeout = isTimeout(e);
            throw new ProviderException(timeout ? ProviderException.Kind.TIMEOUT : ProviderException.Kind.UNAVAILABLE,
                    null, null, elapsedMs(started), timeout ? "Registry timed out" : "Registry unreachable");
        } catch (RestClientException e) {
            throw new ProviderException(ProviderException.Kind.UNAVAILABLE, null, null, elapsedMs(started),
                    "Registry call failed: " + e.getClass().getSimpleName());
        }
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException
                    || (t instanceof IOException && String.valueOf(t.getMessage()).toLowerCase().contains("timed out"))) {
                return true;
            }
        }
        return false;
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
