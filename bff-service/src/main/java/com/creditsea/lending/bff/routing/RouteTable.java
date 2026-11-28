package com.creditsea.lending.bff.routing;

import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable, compiled routing table. Matching is by path first (lowest {@code priority}, then most
 * specific pattern), then by method, so a path that exists with another method answers 405 rather
 * than 404.
 */
public final class RouteTable {

    private final RouteConfig config;
    private final List<CompiledRoute> routes;
    private final ErrorMapper errorMapper;
    private final String source;

    public RouteTable(RouteConfig config, List<CompiledRoute> routes, String source) {
        this.config = config;
        this.routes = routes.stream()
                .sorted(Comparator.<CompiledRoute>comparingInt(r -> r.definition().priority())
                        .thenComparing(CompiledRoute::pattern, PathPattern.SPECIFICITY_COMPARATOR))
                .toList();
        this.errorMapper = new ErrorMapper(config.errorMappings());
        this.source = source;
    }

    public static RouteTable empty() {
        return new RouteTable(new RouteConfig("empty", java.time.Instant.EPOCH, List.of(), Map.of(), List.of()), List.of(), "NONE");
    }

    public Match match(String method, String path) {
        PathContainer container = PathContainer.parsePath(path);
        Set<String> allowed = new LinkedHashSet<>();
        for (CompiledRoute route : routes) {
            PathPattern.PathMatchInfo info = route.pattern().matchAndExtract(container);
            if (info == null) {
                continue;
            }
            if (route.definition().method().equalsIgnoreCase(method)) {
                return new Match.Found(route, info.getUriVariables());
            }
            allowed.add(route.definition().method());
        }
        return allowed.isEmpty() ? new Match.NotFound() : new Match.MethodNotAllowed(allowed);
    }

    public RouteConfig.Service service(String code) {
        return config.services().get(code);
    }

    public ErrorMapper errorMapper() {
        return errorMapper;
    }

    public RouteConfig config() {
        return config;
    }

    public List<CompiledRoute> routes() {
        return routes;
    }

    /** Where this table came from: DB (fresh load) or REDIS (shared snapshot). */
    public String source() {
        return source;
    }

    public sealed interface Match {
        record Found(CompiledRoute route, Map<String, String> pathVariables) implements Match {
        }

        record MethodNotAllowed(Set<String> allowed) implements Match {
        }

        record NotFound() implements Match {
        }
    }
}
