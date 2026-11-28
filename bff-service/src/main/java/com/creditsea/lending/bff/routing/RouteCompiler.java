package com.creditsea.lending.bff.routing;

import com.creditsea.lending.bff.rules.AuthRequiredRule;
import com.creditsea.lending.bff.rules.RouteRule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Validates the route configuration and compiles it into a {@link RouteTable}. Every problem is
 * caught here, once, rather than per request:
 * <ul>
 *     <li>unknown rule type, a rule in a phase it does not support, or invalid parameters</li>
 *     <li>a rule that needs the caller (or a path template using {customerId}, {userId},
 *         {sessionId}) without an earlier AUTH_REQUIRED</li>
 *     <li>a route without targets, a target pointing at an unknown service, an AGGREGATE target
 *         without a response key</li>
 * </ul>
 * A faulty route is kept in the table but marked unusable (503), so it fails closed and visibly
 * instead of silently skipping a security rule.
 */
@Component
public class RouteCompiler {

    static final Set<String> CONTEXT_VARIABLES = Set.of("customerId", "userId", "sessionId");
    private static final Logger log = LoggerFactory.getLogger(RouteCompiler.class);
    private static final Pattern TEMPLATE_VARIABLE = Pattern.compile("\\{([A-Za-z0-9_]+)}");

    private final Map<String, RouteRule<?>> rules;
    private final JsonMapper json;
    private final PathPatternParser parser = new PathPatternParser();

    public RouteCompiler(List<RouteRule<?>> rules, JsonMapper json) {
        this.rules = rules.stream().collect(Collectors.toUnmodifiableMap(r -> r.type().toUpperCase(Locale.ROOT), Function.identity()));
        this.json = json;
    }

    public RouteTable compile(RouteConfig config, String source) {
        List<CompiledRoute> compiled = new ArrayList<>();
        for (RouteConfig.Route route : config.routes()) {
            PathPattern pattern;
            try {
                pattern = parser.parse(route.pathPattern());
            } catch (RuntimeException e) {
                log.error("Route {} has an invalid path pattern; skipped", route.key());
                continue;
            }
            compiled.add(compileRoute(route, pattern, config));
        }
        compiled.stream().filter(r -> !r.isUsable())
                .forEach(r -> log.error("Route {} is out of service: {}", r.key(), r.problem()));
        return new RouteTable(config, compiled, source);
    }

    @SuppressWarnings("unchecked")
    private CompiledRoute compileRoute(RouteConfig.Route route, PathPattern pattern, RouteConfig config) {
        List<CompiledRoute.BoundRule> pre = new ArrayList<>();
        List<CompiledRoute.BoundRule> post = new ArrayList<>();
        String problem = null;
        boolean authenticated = false;

        for (RouteConfig.Rule rule : route.rules()) {
            if (!rule.enabled()) {
                continue;
            }
            RouteRule<Object> implementation = (RouteRule<Object>) rules.get(rule.type().toUpperCase(Locale.ROOT));
            RouteRule.Phase phase;
            try {
                phase = RouteRule.Phase.valueOf(rule.phase());
            } catch (IllegalArgumentException e) {
                problem = firstOf(problem, "rule " + rule.type() + " has unknown phase " + rule.phase());
                continue;
            }
            if (implementation == null) {
                problem = firstOf(problem, "unknown rule type " + rule.type());
                continue;
            }
            if (!implementation.phases().contains(phase)) {
                problem = firstOf(problem, "rule " + rule.type() + " cannot run in phase " + phase);
                continue;
            }
            if (implementation.requiresPrincipal() && phase == RouteRule.Phase.PRE && !authenticated) {
                problem = firstOf(problem, "rule " + rule.type() + " must come after " + AuthRequiredRule.TYPE);
            }
            Object params;
            try {
                JsonNode node = rule.params() == null ? json.createObjectNode() : json.readTree(rule.params());
                params = implementation.parse(node);
            } catch (RuntimeException e) {
                problem = firstOf(problem, "rule " + rule.type() + " has invalid params: " + e.getMessage());
                continue;
            }
            CompiledRoute.BoundRule bound = new CompiledRoute.BoundRule(implementation, params, rule.id());
            if (phase == RouteRule.Phase.PRE) {
                pre.add(bound);
                authenticated |= AuthRequiredRule.TYPE.equals(implementation.type());
            } else {
                post.add(bound);
            }
        }

        if (!authenticated && post.stream().anyMatch(b -> b.rule().requiresPrincipal())) {
            problem = firstOf(problem, "a POST rule needs the caller but the route has no " + AuthRequiredRule.TYPE);
        }
        if (route.targets().isEmpty()) {
            problem = firstOf(problem, "route has no targets");
        }
        boolean aggregate = "AGGREGATE".equals(route.mode());
        for (RouteConfig.Target target : route.targets()) {
            RouteConfig.Service service = config.services().get(target.serviceCode());
            if (service == null) {
                problem = firstOf(problem, "target points at unknown service " + target.serviceCode());
            }
            if (aggregate && (target.responseKey() == null || target.responseKey().isBlank())) {
                problem = firstOf(problem, "AGGREGATE target " + target.order() + " needs a response_key");
            }
            if (!authenticated && usesContextVariable(target.pathTemplate())) {
                problem = firstOf(problem, "path template uses caller context but the route has no " + AuthRequiredRule.TYPE);
            }
        }
        if (!aggregate && route.targets().size() > 1) {
            problem = firstOf(problem, "PROXY route must have exactly one target");
        }
        return new CompiledRoute(route, pattern, List.copyOf(pre), List.copyOf(post), problem);
    }

    static boolean usesContextVariable(String template) {
        Matcher matcher = TEMPLATE_VARIABLE.matcher(template);
        while (matcher.find()) {
            if (CONTEXT_VARIABLES.contains(matcher.group(1))) {
                return true;
            }
        }
        return false;
    }

    private static String firstOf(String existing, String candidate) {
        return existing != null ? existing : candidate;
    }
}
