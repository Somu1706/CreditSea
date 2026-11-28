package com.creditsea.lending.bff.routing;

import com.creditsea.lending.bff.gateway.GatewayExchange;
import com.creditsea.lending.bff.rules.RouteRule;
import org.springframework.web.util.pattern.PathPattern;

import java.util.List;

/**
 * A route ready to serve: its parsed path pattern and its rules bound to their validated
 * parameters. {@link #problem()} is set when the configuration is unusable (unknown rule type, bad
 * parameters, wrong order); such a route answers 503 rather than running without its rules.
 */
public record CompiledRoute(RouteConfig.Route definition, PathPattern pattern, List<BoundRule> preRules,
                            List<BoundRule> postRules, String problem) {

    public String key() {
        return definition.key();
    }

    public boolean isUsable() {
        return problem == null;
    }

    /** A rule with its parsed parameters. */
    public record BoundRule(RouteRule<Object> rule, Object params, String id) {

        public void apply(GatewayExchange exchange) {
            rule.apply(exchange, params);
        }

        public String type() {
            return rule.type();
        }
    }
}
