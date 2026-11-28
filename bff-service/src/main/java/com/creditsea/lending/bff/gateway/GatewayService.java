package com.creditsea.lending.bff.gateway;

import com.creditsea.lending.bff.config.BffProperties;
import com.creditsea.lending.bff.context.CustomerContextResolver;
import com.creditsea.lending.bff.envelope.ApiResponse;
import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.envelope.GatewayException;
import com.creditsea.lending.bff.proxy.DownstreamInvoker;
import com.creditsea.lending.bff.proxy.DownstreamResult;
import com.creditsea.lending.bff.proxy.ResponseTranslator;
import com.creditsea.lending.bff.routing.CompiledRoute;
import com.creditsea.lending.bff.routing.RouteConfig;
import com.creditsea.lending.bff.routing.RouteTable;
import com.creditsea.lending.bff.routing.RouteTableProvider;
import com.creditsea.lending.commons.web.RequestIds;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The gateway pipeline for every public request:
 * <ol>
 *     <li>match the route (404 / 405 / 503 if disabled or misconfigured)</li>
 *     <li>run its PRE rules in order (authentication, customer-status preconditions, rate limits)</li>
 *     <li>forward to the target, or, for AGGREGATE routes, call all targets in parallel and merge</li>
 *     <li>on success run POST rules (cache evictions), then wrap the result in the envelope</li>
 * </ol>
 * Nothing here knows about specific APIs; that is all configuration.
 */
@Service
public class GatewayService {

    private static final Logger log = LoggerFactory.getLogger(GatewayService.class);

    private final RouteTableProvider routes;
    private final CustomerContextResolver customers;
    private final DownstreamInvoker invoker;
    private final ResponseTranslator translator;
    private final BffProperties properties;
    private final JsonMapper json;
    private final ExecutorService fanOut = Executors.newVirtualThreadPerTaskExecutor();

    public GatewayService(RouteTableProvider routes, CustomerContextResolver customers, DownstreamInvoker invoker,
                          ResponseTranslator translator, BffProperties properties, JsonMapper json) {
        this.routes = routes;
        this.customers = customers;
        this.invoker = invoker;
        this.translator = translator;
        this.properties = properties;
        this.json = json;
    }

    public ResponseEntity<ApiResponse> handle(HttpServletRequest request, byte[] body) {
        long started = System.nanoTime();
        String route = null;
        int status = 500;
        try {
            if (body != null && body.length > properties.maxBodySize().toBytes()) {
                throw GatewayException.of(BffErrorCode.PAYLOAD_TOO_LARGE);
            }
            RouteTable table = routes.table();
            RouteTable.Match match = table.match(request.getMethod(), request.getRequestURI());
            CompiledRoute compiled = switch (match) {
                case RouteTable.Match.NotFound notFound -> throw GatewayException.of(BffErrorCode.ROUTE_NOT_FOUND);
                case RouteTable.Match.MethodNotAllowed notAllowed -> throw new GatewayException(405,
                        BffErrorCode.METHOD_NOT_ALLOWED.code(), BffErrorCode.METHOD_NOT_ALLOWED.defaultMessage(), null, null,
                        Map.of("Allow", String.join(", ", notAllowed.allowed())));
                case RouteTable.Match.Found found -> found.route();
            };
            route = compiled.key();
            MDC.put("route", route);
            if (!compiled.definition().enabled()) {
                throw GatewayException.of(BffErrorCode.ROUTE_DISABLED);
            }
            if (!compiled.isUsable()) {
                throw GatewayException.of(BffErrorCode.ROUTE_MISCONFIGURED);
            }

            GatewayExchange exchange = new GatewayExchange(request, body, clientIp(request), compiled,
                    ((RouteTable.Match.Found) match).pathVariables(), json, customers::resolve);
            compiled.preRules().forEach(rule -> rule.apply(exchange));

            Instant deadline = Instant.now().plus(Duration.ofMillis(compiled.definition().timeoutMs()));
            ResponseEntity<ApiResponse> response = "AGGREGATE".equals(compiled.definition().mode())
                    ? aggregate(exchange, compiled, table, deadline)
                    : proxy(exchange, compiled, table, deadline);
            runPostRules(exchange, compiled);
            status = response.getStatusCode().value();
            return response;
        } catch (GatewayException e) {
            status = e.status();
            throw e;
        } finally {
            log.info("{} {} -> {} route={} {} ms", request.getMethod(), request.getRequestURI(), status,
                    route == null ? "-" : route, (System.nanoTime() - started) / 1_000_000);
            MDC.remove("route");
        }
    }

    private ResponseEntity<ApiResponse> proxy(GatewayExchange exchange, CompiledRoute route, RouteTable table, Instant deadline) {
        RouteConfig.Target target = route.definition().targets().getFirst();
        DownstreamResult result = invoker.invoke(exchange, target, service(table, target), deadline);
        if (!result.isSuccess()) {
            throw translator.error(result, table.errorMapper());
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(result.status() == 204 ? 200 : result.status());
        result.headers().forEach(builder::header);
        return builder.body(ApiResponse.ok(translator.data(result), meta(route, List.of())));
    }

    /**
     * Calls every target in parallel. A failing required part fails the request; a failing optional
     * part becomes {@code null} with a warning in {@code meta}, and an optional part that does not
     * exist yet (404) is simply {@code null}.
     */
    private ResponseEntity<ApiResponse> aggregate(GatewayExchange exchange, CompiledRoute route, RouteTable table,
                                                  Instant deadline) {
        exchange.principal().ifPresent(p -> exchange.customer());   // resolve shared context once, before fanning out
        List<RouteConfig.Target> targets = route.definition().targets();
        Map<String, String> logContext = MDC.getCopyOfContextMap();
        List<CompletableFuture<DownstreamResult>> calls = targets.stream()
                .map(target -> CompletableFuture.supplyAsync(
                        () -> withLogContext(logContext, () -> invoker.invoke(exchange, target, service(table, target), deadline)),
                        fanOut))
                .toList();

        Map<String, Object> data = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            RouteConfig.Target target = targets.get(i);
            DownstreamResult result;
            try {
                result = calls.get(i).join();
            } catch (CompletionException e) {
                GatewayException failure = e.getCause() instanceof GatewayException g ? g
                        : GatewayException.of(BffErrorCode.DOWNSTREAM_ERROR);
                if (target.required()) {
                    throw failure;
                }
                data.put(target.responseKey(), null);
                warnings.add(target.responseKey() + "_unavailable");
                continue;
            }
            if (result.isSuccess()) {
                data.put(target.responseKey(), translator.data(result));
            } else if (target.required()) {
                throw translator.error(result, table.errorMapper());
            } else {
                data.put(target.responseKey(), null);
                if (result.status() != 404) {
                    warnings.add(target.responseKey() + "_unavailable");
                }
            }
        }
        return ResponseEntity.ok(ApiResponse.ok(data, meta(route, warnings)));
    }

    /** Runs on a fan-out thread with the request's correlation id, so downstream calls and logs carry it. */
    private static <T> T withLogContext(Map<String, String> context, java.util.function.Supplier<T> work) {
        if (context != null) {
            MDC.setContextMap(context);
        }
        try {
            return work.get();
        } finally {
            MDC.clear();
        }
    }

    /** POST rules must not turn a successful response into a failure: problems are logged only. */
    private static void runPostRules(GatewayExchange exchange, CompiledRoute route) {
        for (CompiledRoute.BoundRule rule : route.postRules()) {
            try {
                rule.apply(exchange);
            } catch (RuntimeException e) {
                log.warn("POST rule {} failed on {}: {}", rule.type(), route.key(), e.getClass().getSimpleName());
            }
        }
    }

    private static RouteConfig.Service service(RouteTable table, RouteConfig.Target target) {
        RouteConfig.Service service = table.service(target.serviceCode());
        if (service == null || !service.enabled()) {
            throw GatewayException.of(BffErrorCode.DOWNSTREAM_UNAVAILABLE);
        }
        return service;
    }

    private String clientIp(HttpServletRequest request) {
        if (properties.trustForwardedFor()) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
        }
        return request.getRemoteAddr();
    }

    private static ApiResponse.Meta meta(CompiledRoute route, List<String> warnings) {
        return new ApiResponse.Meta(RequestIds.current(), Instant.now(), route.key(), warnings);
    }

    @PreDestroy
    void shutdown() {
        fanOut.shutdown();
    }
}
