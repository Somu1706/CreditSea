package com.creditsea.lending.bff.rules;

import com.creditsea.lending.bff.gateway.GatewayExchange;
import tools.jackson.databind.JsonNode;

import java.util.Set;

/**
 * A rule a route can carry, configured by a {@code route_rules} row. Rules are Spring beans
 * found by {@link #type()}: adding a rule type means adding one class, with no change to the engine
 * or the schema.
 *
 * <p>Parameters are parsed and validated when the route table is loaded, not per request, so a
 * typo in a row is caught once and the route is taken out of service rather than served without
 * its rule.
 *
 * @param <P> the rule's typed parameters
 */
public interface RouteRule<P> {

    enum Phase { PRE, POST }

    /** Matches {@code route_rules.rule_type}. */
    String type();

    /** Phases this rule may be configured in. */
    Set<Phase> phases();

    /** True if the rule needs an authenticated caller; such rules must come after AUTH_REQUIRED. */
    default boolean requiresPrincipal() {
        return false;
    }

    /** Parses and validates {@code route_rules.params}. */
    P parse(JsonNode params);

    /**
     * PRE: reject the request by throwing a {@code GatewayException}, or return to continue.
     * POST: runs after a successful downstream response; must not fail the response.
     */
    void apply(GatewayExchange exchange, P params);
}
