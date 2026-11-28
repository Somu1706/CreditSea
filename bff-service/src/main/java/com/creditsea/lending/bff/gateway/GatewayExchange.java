package com.creditsea.lending.bff.gateway;

import com.creditsea.lending.bff.context.CustomerContext;
import com.creditsea.lending.bff.context.Principal;
import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.envelope.GatewayException;
import com.creditsea.lending.bff.routing.CompiledRoute;
import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Everything known about one public request while it moves through the rule chain and out to a
 * downstream service. Expensive facts (customer context, JSON body) are computed only when a rule
 * or path template asks for them, so public routes never touch Customer Service.
 */
public final class GatewayExchange {

    private final HttpServletRequest request;
    private final byte[] body;
    private final String clientIp;
    private final CompiledRoute route;
    private final Map<String, String> pathVariables;
    private final JsonMapper json;
    private final Function<String, Optional<CustomerContext>> customerLookup;

    private Principal principal;
    private Optional<CustomerContext> customer;
    private JsonNode jsonBody;
    private boolean jsonParsed;

    public GatewayExchange(HttpServletRequest request, byte[] body, String clientIp, CompiledRoute route,
                           Map<String, String> pathVariables, JsonMapper json,
                           Function<String, Optional<CustomerContext>> customerLookup) {
        this.request = request;
        this.body = body == null ? new byte[0] : body;
        this.clientIp = clientIp;
        this.route = route;
        this.pathVariables = Map.copyOf(pathVariables);
        this.json = json;
        this.customerLookup = customerLookup;
    }

    public String header(String name) {
        return request.getHeader(name);
    }

    public String method() {
        return request.getMethod();
    }

    public String rawQuery() {
        return request.getQueryString();
    }

    public byte[] body() {
        return body;
    }

    public String clientIp() {
        return clientIp;
    }

    public CompiledRoute route() {
        return route;
    }

    public Map<String, String> pathVariables() {
        return pathVariables;
    }

    public void authenticate(Principal principal) {
        this.principal = principal;
    }

    public Optional<Principal> principal() {
        return Optional.ofNullable(principal);
    }

    /** The principal, or 401 if no AUTH_REQUIRED rule ran (a misconfigured route fails closed). */
    public Principal requirePrincipal() {
        if (principal == null) {
            throw GatewayException.of(BffErrorCode.UNAUTHENTICATED);
        }
        return principal;
    }

    /** The caller's customer record, looked up once per request and only if needed. */
    public Optional<CustomerContext> customer() {
        if (customer == null) {
            customer = customerLookup.apply(requirePrincipal().userId());
        }
        return customer;
    }

    /** Replaces the customer context, e.g. after a rule re-read it from the source of truth. */
    public void replaceCustomer(Optional<CustomerContext> fresh) {
        this.customer = fresh;
    }

    /** The customer context if some rule or template already resolved it; never triggers a lookup. */
    public Optional<CustomerContext> resolvedCustomer() {
        return customer == null ? Optional.empty() : customer;
    }

    /** The request body as JSON, or null if empty. Malformed JSON is a 400. */
    public JsonNode jsonBody() {
        if (!jsonParsed) {
            jsonParsed = true;
            if (body.length > 0) {
                try {
                    jsonBody = json.readTree(body);
                } catch (JacksonException e) {
                    throw GatewayException.of(BffErrorCode.MALFORMED_REQUEST);
                }
            }
        }
        return jsonBody;
    }
}
