package com.creditsea.lending.bff.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Request and response bodies of the route admin API. */
public final class RouteAdminDtos {

    private RouteAdminDtos() {
    }

    public record CreateRouteRequest(
            @NotBlank @Size(max = 80) String routeKey,
            @NotBlank @Pattern(regexp = "GET|POST|PUT|PATCH|DELETE") String method,
            @NotBlank @Pattern(regexp = "^/.*") @Size(max = 200) String pathPattern,
            @Pattern(regexp = "PROXY|AGGREGATE") String mode,
            @Min(100) @Max(60000) Integer timeoutMs,
            Integer priority,
            Boolean enabled,
            @Size(max = 255) String description,
            @NotEmpty @Valid List<TargetRequest> targets,
            @Valid List<RuleRequest> rules) {
    }

    public record TargetRequest(
            @NotBlank String serviceCode,
            @NotBlank @Pattern(regexp = "GET|POST|PUT|PATCH|DELETE") String method,
            @NotBlank @Pattern(regexp = "^/.*") String pathTemplate,
            String responseKey,
            Boolean required,
            Integer timeoutMs,
            @Min(0) @Max(3) Integer retryAttempts,
            Boolean forwardBody,
            Boolean forwardQuery,
            Map<String, Object> injectedFields) {
    }

    public record RuleRequest(
            @NotBlank String type,
            @Pattern(regexp = "PRE|POST") String phase,
            Map<String, Object> params) {
    }

    public record UpdateRouteRequest(Boolean enabled, @Min(100) @Max(60000) Integer timeoutMs, Integer priority,
                                     @Size(max = 255) String description) {
    }

    public record RouteView(String routeKey, String method, String pathPattern, String mode, int timeoutMs, int priority,
                            boolean enabled, boolean usable, String problem, List<String> preRules, List<String> postRules,
                            List<String> targets) {
    }

    public record CacheView(String fingerprint, Instant loadedAt, String source, int routes, int enabledRoutes,
                            List<String> unusableRoutes) {
    }
}
