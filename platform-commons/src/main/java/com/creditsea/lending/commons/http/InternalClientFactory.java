package com.creditsea.lending.commons.http;

import com.creditsea.lending.commons.security.ServiceTokenSigner;
import com.creditsea.lending.commons.web.RequestIds;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Executors;

/**
 * Builds {@link RestClient}s for calling other internal services. Every client built here:
 * <ul>
 *     <li>has an explicit connect and read timeout (no call can hang a thread forever)</li>
 *     <li>forwards the current {@code X-Request-Id}</li>
 *     <li>attaches a fresh service token addressed to the callee</li>
 * </ul>
 * Retries are deliberately not added here: whether a call is safe to retry depends on the
 * operation, so callers opt in per call.
 */
public class InternalClientFactory {

    private final RestClient.Builder builderTemplate;
    private final ServiceTokenSigner signer;

    public InternalClientFactory(RestClient.Builder builderTemplate, ServiceTokenSigner signer) {
        this.builderTemplate = builderTemplate;
        this.signer = signer;
    }

    /**
     * @param baseUrl        e.g. {@code http://customer-service:8082}
     * @param audience       the callee's service name, e.g. {@code customer-service}
     * @param connectTimeout TCP connect timeout
     * @param readTimeout    time allowed for the response
     */
    public RestClient create(String baseUrl, String audience, Duration connectTimeout, Duration readTimeout) {
        return builderTemplate.clone()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory(connectTimeout, readTimeout))
                .requestInterceptor(requestIdPropagation())
                .requestInterceptor(serviceToken(audience))
                .build();
    }

    /** A request factory with the given timeouts, running blocking I/O on virtual threads. */
    public static JdkClientHttpRequestFactory requestFactory(Duration connectTimeout, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .version(HttpClient.Version.HTTP_1_1)
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        return factory;
    }

    public static ClientHttpRequestInterceptor requestIdPropagation() {
        return (request, body, execution) -> {
            String requestId = RequestIds.current();
            if (requestId != null && !request.getHeaders().containsHeader(RequestIds.HEADER)) {
                request.getHeaders().set(RequestIds.HEADER, requestId);
            }
            return execution.execute(request, body);
        };
    }

    public ClientHttpRequestInterceptor serviceToken(String audience) {
        return (request, body, execution) -> {
            request.getHeaders().set(ServiceTokenSigner.HEADER, signer.sign(audience));
            return execution.execute(request, body);
        };
    }
}
