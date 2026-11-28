package com.creditsea.lending.bff.routing;

import com.creditsea.lending.bff.context.CustomerContextResolver;
import com.creditsea.lending.bff.context.TokenAuthenticator;
import com.creditsea.lending.bff.ratelimit.SlidingWindowRateLimiter;
import com.creditsea.lending.bff.rules.AuthRequiredRule;
import com.creditsea.lending.bff.rules.CacheEvictionRules;
import com.creditsea.lending.bff.rules.CustomerStatusInRule;
import com.creditsea.lending.bff.rules.RateLimitRule;
import com.creditsea.lending.bff.rules.RouteRule;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Route matching, compile-time validation of route configuration, and error mapping. */
class RoutingEngineTest {

    static final RouteConfig.Service KYC = new RouteConfig.Service("KYC", "http://kyc", "kyc-service", 1000, 3000, true);

    final JsonMapper json = JsonMapper.builder().build();
    final CacheEvictionRules evictions = new CacheEvictionRules();
    final RouteCompiler compiler = new RouteCompiler(List.<RouteRule<?>>of(
            new AuthRequiredRule(mock(TokenAuthenticator.class)),
            new CustomerStatusInRule(mock(CustomerContextResolver.class)),
            new RateLimitRule(mock(SlidingWindowRateLimiter.class)),
            ruleOf(evictions, "customer")), json);

    @SuppressWarnings("unchecked")
    static RouteRule<?> ruleOf(CacheEvictionRules config, String which) {
        return config.evictCustomerContextRule(mock(CustomerContextResolver.class));
    }

    static RouteConfig.Route route(String key, String method, String path, List<RouteConfig.Rule> rules, String template) {
        return new RouteConfig.Route(key, key, method, path, "PROXY", 3000, 100, true,
                List.of(new RouteConfig.Target(1, "KYC", "GET", template, null, true, null, 0, false, true, null)), rules);
    }

    static RouteConfig.Rule rule(String type, int order, String params) {
        return new RouteConfig.Rule(type + order, type, "PRE", order, params, true);
    }

    RouteTable table(RouteConfig.Route... routes) {
        return compiler.compile(new RouteConfig("fp", Instant.now(), List.of(routes), Map.of("KYC", KYC), List.of()), "DB");
    }

    @Nested
    class Matching {

        @Test
        void matchesMethodAndPathAndExtractsVariables() {
            RouteTable table = table(route("kyc.request", "GET", "/v1/kyc/requests/{id}", List.of(), "/internal/kyc/requests/{id}"));

            RouteTable.Match match = table.match("GET", "/v1/kyc/requests/abc-123");

            assertThat(match).isInstanceOfSatisfying(RouteTable.Match.Found.class,
                    found -> assertThat(found.pathVariables()).containsEntry("id", "abc-123"));
        }

        @Test
        void distinguishesUnknownPathFromWrongMethod() {
            RouteTable table = table(route("kyc.status", "GET", "/v1/kyc/status", List.of(), "/internal/x"));

            assertThat(table.match("GET", "/v1/nope")).isInstanceOf(RouteTable.Match.NotFound.class);
            assertThat(table.match("DELETE", "/v1/kyc/status")).isInstanceOfSatisfying(RouteTable.Match.MethodNotAllowed.class,
                    m -> assertThat(m.allowed()).containsExactly("GET"));
        }

        @Test
        void prefersTheMoreSpecificPatternAtEqualPriority() {
            RouteTable table = table(
                    route("kyc.any", "GET", "/v1/kyc/{anything}", List.of(), "/internal/a"),
                    route("kyc.status", "GET", "/v1/kyc/status", List.of(), "/internal/b"));

            assertThat(((RouteTable.Match.Found) table.match("GET", "/v1/kyc/status")).route().key()).isEqualTo("kyc.status");
            assertThat(((RouteTable.Match.Found) table.match("GET", "/v1/kyc/other")).route().key()).isEqualTo("kyc.any");
        }
    }

    @Nested
    class Validation {

        @Test
        void aWellFormedRouteIsUsableWithRulesInOrder() {
            RouteTable table = table(route("kyc.initiate", "GET", "/v1/a", List.of(
                    rule("AUTH_REQUIRED", 1, "{}"),
                    rule("CUSTOMER_STATUS_IN", 2, "{\"allowed\":[\"REGISTERED\",\"KYC_REJECTED\"]}"),
                    rule("RATE_LIMIT", 3, "{\"key\":\"customer\",\"limit\":5,\"windowSeconds\":3600}")),
                    "/internal/kyc/customers/{customerId}/latest"));

            CompiledRoute compiled = table.routes().getFirst();
            assertThat(compiled.isUsable()).isTrue();
            assertThat(compiled.preRules()).extracting(CompiledRoute.BoundRule::type)
                    .containsExactly("AUTH_REQUIRED", "CUSTOMER_STATUS_IN", "RATE_LIMIT");
        }

        @Test
        void unknownRuleTypeTakesTheRouteOutOfService() {
            assertThat(problem(List.of(rule("GEO_FENCE", 1, "{}")), "/internal/x")).contains("unknown rule type GEO_FENCE");
        }

        @Test
        void invalidParametersTakeTheRouteOutOfService() {
            assertThat(problem(List.of(rule("RATE_LIMIT", 1, "{\"key\":\"ip\",\"limit\":0,\"windowSeconds\":60}")), "/internal/x"))
                    .contains("invalid params");
            assertThat(problem(List.of(rule("AUTH_REQUIRED", 1, "{}"), rule("CUSTOMER_STATUS_IN", 2, "{\"allowed\":[\"APPROVED\"]}")), "/internal/x"))
                    .contains("unknown customer status");
        }

        @Test
        void customerRulesMustFollowAuthentication() {
            assertThat(problem(List.of(rule("CUSTOMER_STATUS_IN", 1, "{\"allowed\":[\"REGISTERED\"]}"),
                    rule("AUTH_REQUIRED", 2, "{}")), "/internal/x")).contains("must come after AUTH_REQUIRED");
        }

        @Test
        void callerContextInAPathNeedsAuthentication() {
            assertThat(problem(List.of(), "/internal/customers/{customerId}")).contains("caller context");
        }

        @Test
        void aRuleInTheWrongPhaseIsRejected() {
            RouteConfig.Rule postAuth = new RouteConfig.Rule("r", "AUTH_REQUIRED", "POST", 1, "{}", true);
            assertThat(problem(List.of(postAuth), "/internal/x")).contains("cannot run in phase POST");
        }

        @Test
        void disabledRulesAreIgnored() {
            RouteConfig.Rule disabled = new RouteConfig.Rule("r", "GEO_FENCE", "PRE", 1, "{}", false);
            assertThat(problem(List.of(disabled), "/internal/x")).isNull();
        }

        private String problem(List<RouteConfig.Rule> rules, String template) {
            return table(route("r", "GET", "/v1/r", rules, template)).routes().getFirst().problem();
        }
    }

    @Nested
    class ErrorMapping {

        final ErrorMapper mapper = new ErrorMapper(List.of(
                new RouteConfig.ErrorMapping("*", "UNAUTHENTICATED_SERVICE", "DOWNSTREAM_ERROR", 502, "x"),
                new RouteConfig.ErrorMapping("KYC", "KYC_NOT_FOUND", "KYC_NOT_STARTED", 404, "y"),
                new RouteConfig.ErrorMapping("*", "KYC_NOT_FOUND", "GENERIC", 404, "z")));

        @Test
        void exactServiceMappingWinsOverWildcard() {
            assertThat(mapper.map("KYC", "KYC_NOT_FOUND")).hasValueSatisfying(m -> assertThat(m.publicCode()).isEqualTo("KYC_NOT_STARTED"));
            assertThat(mapper.map("CUSTOMER", "KYC_NOT_FOUND")).hasValueSatisfying(m -> assertThat(m.publicCode()).isEqualTo("GENERIC"));
            assertThat(mapper.map("AUTH", "UNAUTHENTICATED_SERVICE")).hasValueSatisfying(m -> assertThat(m.httpStatus()).isEqualTo(502));
            assertThat(mapper.map("AUTH", "OTP_INVALID")).isEmpty();
        }
    }
}
