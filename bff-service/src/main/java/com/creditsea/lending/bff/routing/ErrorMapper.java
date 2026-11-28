package com.creditsea.lending.bff.routing;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Translates downstream error codes into public ones, from {@code error_mappings}. Lookup order:
 * the exact (service, code) pair, then the wildcard ({@code '*'}, code). Unmapped codes pass
 * through unchanged.
 */
public final class ErrorMapper {

    private final Map<String, RouteConfig.ErrorMapping> mappings = new HashMap<>();

    public ErrorMapper(List<RouteConfig.ErrorMapping> rows) {
        rows.forEach(row -> mappings.put(row.serviceCode() + "/" + row.downstreamCode(), row));
    }

    public Optional<RouteConfig.ErrorMapping> map(String serviceCode, String downstreamCode) {
        if (downstreamCode == null) {
            return Optional.empty();
        }
        RouteConfig.ErrorMapping exact = mappings.get(serviceCode + "/" + downstreamCode);
        return Optional.ofNullable(exact != null ? exact : mappings.get("*/" + downstreamCode));
    }
}
