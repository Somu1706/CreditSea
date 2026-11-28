package com.creditsea.lending.bff.proxy;

import com.creditsea.lending.bff.context.CustomerContext;
import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.envelope.GatewayException;
import com.creditsea.lending.bff.gateway.GatewayExchange;
import com.creditsea.lending.bff.routing.RouteConfig;
import com.creditsea.lending.commons.security.ServiceTokenSigner;
import com.creditsea.lending.commons.web.RequestIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Calls one route target. Builds the downstream request from configuration:
 * <ul>
 *     <li><b>path</b>: the target's template with context variables ({customerId}, {userId},
 *         {sessionId}) taken from the verified caller, never from client input, and public path
 *         variables URL-encoded</li>
 *     <li><b>headers</b>: an allowlist from the client (content type, Idempotency-Key, If-Match,
 *         device id, user agent) plus the caller context, correlation id and a service token for
 *         the target; the client's Authorization header never leaves the BFF</li>
 *     <li><b>body</b>: forwarded as is, or with {@code injected_fields} merged in</li>
 *     <li><b>timeout</b>: the target's (or its service's) timeout, capped by what is left of the
 *         route's budget</li>
 *     <li><b>retries</b>: only for GET targets configured with {@code retry_attempts}, on timeouts,
 *         connection errors and 5xx</li>
 * </ul>
 */
@Component
public class DownstreamInvoker {

    private static final Logger log = LoggerFactory.getLogger(DownstreamInvoker.class);
    private static final Pattern TEMPLATE_VARIABLE = Pattern.compile("\\{([A-Za-z0-9_]+)}");
    private static final List<String> FORWARDED_HEADERS = List.of("Accept", "Accept-Language", "Idempotency-Key",
            "If-Match", "User-Agent", "X-Device-Id");
    private static final List<String> RETURNED_HEADERS = List.of("ETag", "Retry-After", "Idempotent-Replayed");
    private static final Set<String> BODY_METHODS = Set.of("POST", "PUT", "PATCH");

    private final ServiceTokenSigner signer;
    private final JsonMapper json;
    private final Map<String, HttpClient> clients = new ConcurrentHashMap<>();

    public DownstreamInvoker(ServiceTokenSigner signer, JsonMapper json) {
        this.signer = signer;
        this.json = json;
    }

    public DownstreamResult invoke(GatewayExchange exchange, RouteConfig.Target target, RouteConfig.Service service,
                                   Instant deadline) {
        URI uri = uri(exchange, target, service);
        byte[] body = body(exchange, target);
        int attempts = "GET".equals(target.method()) ? 1 + target.retryAttempts() : 1;
        GatewayException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            Duration timeout = timeout(target, service, deadline);
            try {
                DownstreamResult result = send(exchange, target, service, uri, body, timeout);
                if (result.status() < 500 || attempt == attempts) {
                    return result;
                }
                log.warn("{} answered {}, retrying", service.code(), result.status());
            } catch (GatewayException e) {
                last = e;
                if (attempt == attempts) {
                    throw e;
                }
                log.warn("{} call failed ({}), retrying", service.code(), e.code());
            }
            sleep(100L * attempt);
        }
        throw last;
    }

    private DownstreamResult send(GatewayExchange exchange, RouteConfig.Target target, RouteConfig.Service service,
                                  URI uri, byte[] body, Duration timeout) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(timeout);
        for (String name : FORWARDED_HEADERS) {
            String value = exchange.header(name);
            if (value != null) {
                request.header(name, value);
            }
        }
        request.header(RequestIds.HEADER, RequestIds.current())
                .header(ServiceTokenSigner.HEADER, signer.sign(service.audience()));
        if (exchange.clientIp() != null) {
            request.header("X-Client-Ip", exchange.clientIp());
        }
        exchange.principal().ifPresent(p -> request.header("X-User-Id", p.userId()).header("X-Session-Id", p.sessionId()));
        exchange.resolvedCustomer().ifPresent(c -> request.header("X-Customer-Id", c.customerId()));

        if (body != null) {
            request.header("Content-Type", "application/json")
                    .method(target.method(), HttpRequest.BodyPublishers.ofByteArray(body));
        } else {
            request.method(target.method(), HttpRequest.BodyPublishers.noBody());
        }
        long started = System.nanoTime();
        try {
            HttpResponse<byte[]> response = client(service).send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            Map<String, String> headers = new LinkedHashMap<>();
            RETURNED_HEADERS.forEach(name -> response.headers().firstValue(name).ifPresent(v -> headers.put(name, v)));
            log.debug("{} {} -> {} in {} ms", target.method(), service.code(), response.statusCode(),
                    (System.nanoTime() - started) / 1_000_000);
            return new DownstreamResult(service.code(), response.statusCode(), response.body(),
                    response.headers().firstValue("Content-Type").orElse(null), headers);
        } catch (HttpConnectTimeoutException e) {
            throw GatewayException.of(BffErrorCode.DOWNSTREAM_UNAVAILABLE);
        } catch (HttpTimeoutException e) {
            log.warn("{} timed out after {} ms", service.code(), timeout.toMillis());
            throw GatewayException.of(BffErrorCode.DOWNSTREAM_TIMEOUT);
        } catch (IOException e) {
            log.warn("{} unreachable: {}", service.code(), e.getClass().getSimpleName());
            throw GatewayException.of(BffErrorCode.DOWNSTREAM_UNAVAILABLE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw GatewayException.of(BffErrorCode.DOWNSTREAM_UNAVAILABLE);
        }
    }

    URI uri(GatewayExchange exchange, RouteConfig.Target target, RouteConfig.Service service) {
        Matcher matcher = TEMPLATE_VARIABLE.matcher(target.pathTemplate());
        StringBuilder path = new StringBuilder();
        while (matcher.find()) {
            String value = variable(exchange, matcher.group(1));
            matcher.appendReplacement(path, Matcher.quoteReplacement(UriUtils.encodePathSegment(value, StandardCharsets.UTF_8)));
        }
        matcher.appendTail(path);
        String query = target.forwardQuery() && exchange.rawQuery() != null ? "?" + exchange.rawQuery() : "";
        return URI.create(trimSlash(service.baseUrl()) + path + query);
    }

    /** Context variables come from the verified caller and win over public path variables of the same name. */
    private static String variable(GatewayExchange exchange, String name) {
        return switch (name) {
            case "userId" -> exchange.requirePrincipal().userId();
            case "sessionId" -> exchange.requirePrincipal().sessionId();
            case "customerId" -> exchange.customer().map(CustomerContext::customerId)
                    .orElseThrow(() -> GatewayException.of(BffErrorCode.CUSTOMER_NOT_REGISTERED));
            default -> {
                String value = exchange.pathVariables().get(name);
                if (value == null) {
                    log.error("Route {} template uses unknown variable {}", exchange.route().key(), name);
                    throw GatewayException.of(BffErrorCode.ROUTE_MISCONFIGURED);
                }
                yield value;
            }
        };
    }

    private byte[] body(GatewayExchange exchange, RouteConfig.Target target) {
        if (!target.forwardBody() || !BODY_METHODS.contains(target.method())) {
            return null;
        }
        if (target.injectedFields() == null) {
            return exchange.body().length == 0 ? null : exchange.body();
        }
        JsonNode original = exchange.jsonBody();
        if (original != null && !original.isObject()) {
            throw GatewayException.of(BffErrorCode.MALFORMED_REQUEST);
        }
        ObjectNode merged = original == null ? json.createObjectNode() : ((ObjectNode) original).deepCopy();
        merged.setAll((ObjectNode) json.readTree(target.injectedFields()));
        return json.writeValueAsBytes(merged);
    }

    private static Duration timeout(RouteConfig.Target target, RouteConfig.Service service, Instant deadline) {
        Duration configured = Duration.ofMillis(target.timeoutMs() != null ? target.timeoutMs() : service.defaultTimeoutMs());
        Duration remaining = Duration.between(Instant.now(), deadline);
        if (remaining.isNegative() || remaining.isZero()) {
            throw GatewayException.of(BffErrorCode.DOWNSTREAM_TIMEOUT);
        }
        return configured.compareTo(remaining) < 0 ? configured : remaining;
    }

    private HttpClient client(RouteConfig.Service service) {
        return clients.computeIfAbsent(service.code() + "@" + service.connectTimeoutMs(), key -> HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(service.connectTimeoutMs()))
                .version(HttpClient.Version.HTTP_1_1)
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build());
    }

    private static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
