package com.creditsea.lending.bff.rules;

import com.creditsea.lending.bff.context.CustomerContextResolver;
import com.creditsea.lending.bff.context.TokenAuthenticator;
import com.creditsea.lending.bff.gateway.GatewayExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;

import java.util.Set;
import java.util.function.BiConsumer;

/**
 * POST rules that keep the BFF's caches honest after a request changed what they hold:
 * <ul>
 *     <li>{@code EVICT_CUSTOMER_CONTEXT}: after registration or KYC initiation, the cached customer
 *         status is stale; drop it so the next request reads the new one</li>
 *     <li>{@code EVICT_SESSION_CACHE}: after logout, drop the cached "session active" answer, so the
 *         old access token is refused immediately rather than when the cache expires</li>
 * </ul>
 */
@Configuration
public class CacheEvictionRules {

    @Bean
    public RouteRule<Void> evictCustomerContextRule(CustomerContextResolver customers) {
        return new PostEviction("EVICT_CUSTOMER_CONTEXT",
                (exchange, principalUser) -> customers.evict(exchange.requirePrincipal().userId()));
    }

    @Bean
    public RouteRule<Void> evictSessionCacheRule(TokenAuthenticator tokens) {
        return new PostEviction("EVICT_SESSION_CACHE",
                (exchange, principalUser) -> tokens.evictSession(exchange.requirePrincipal().sessionId()));
    }

    /** Parameterless POST rule that runs an eviction for the authenticated caller. */
    static final class PostEviction implements RouteRule<Void> {

        private final String type;
        private final BiConsumer<GatewayExchange, String> eviction;

        PostEviction(String type, BiConsumer<GatewayExchange, String> eviction) {
            this.type = type;
            this.eviction = eviction;
        }

        @Override
        public String type() {
            return type;
        }

        @Override
        public Set<Phase> phases() {
            return Set.of(Phase.POST);
        }

        @Override
        public boolean requiresPrincipal() {
            return true;
        }

        @Override
        public Void parse(JsonNode params) {
            return null;
        }

        @Override
        public void apply(GatewayExchange exchange, Void params) {
            eviction.accept(exchange, exchange.requirePrincipal().userId());
        }
    }
}
