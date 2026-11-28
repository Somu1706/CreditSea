package com.creditsea.lending.bff.routing;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The routing configuration as loaded from bff_db: plain data, serialisable to JSON so the same
 * snapshot can be cached in Redis and shared by every BFF instance.
 *
 * @param fingerprint cheap change marker computed by the database (see {@link RouteConfigRepository})
 */
public record RouteConfig(String fingerprint, Instant loadedAt, List<Route> routes, Map<String, Service> services,
                          List<ErrorMapping> errorMappings) {

    public record Route(String id, String key, String method, String pathPattern, String mode, int timeoutMs,
                        int priority, boolean enabled, List<Target> targets, List<Rule> rules) {
    }

    /** @param injectedFields JSON object merged into the forwarded body, or null */
    public record Target(int order, String serviceCode, String method, String pathTemplate, String responseKey,
                         boolean required, Integer timeoutMs, int retryAttempts, boolean forwardBody,
                         boolean forwardQuery, String injectedFields) {
    }

    /** @param params the rule's JSON parameters */
    public record Rule(String id, String type, String phase, int order, String params, boolean enabled) {
    }

    public record Service(String code, String baseUrl, String audience, int connectTimeoutMs, int defaultTimeoutMs,
                          boolean enabled) {
    }

    public record ErrorMapping(String serviceCode, String downstreamCode, String publicCode, int httpStatus,
                               String publicMessage) {
    }
}
