package com.creditsea.lending.bff.rules;

import com.creditsea.lending.bff.context.CustomerContext;
import com.creditsea.lending.bff.context.CustomerContextResolver;
import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.envelope.GatewayException;
import com.creditsea.lending.bff.gateway.GatewayExchange;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * {@code CUSTOMER_STATUS_IN}: the caller must be a registered customer whose lifecycle status is
 * one of {@code allowed}. Not registered: 403 CUSTOMER_NOT_REGISTERED. Wrong stage: 409
 * CUSTOMER_STATUS_NOT_ALLOWED with the current status.
 *
 * <p>Params: {@code {"allowed": ["REGISTERED", "KYC_REJECTED"]}}
 */
@Component
public class CustomerStatusInRule implements RouteRule<CustomerStatusInRule.Params> {

    private final CustomerContextResolver customers;

    public CustomerStatusInRule(CustomerContextResolver customers) {
        this.customers = customers;
    }

    public static final String TYPE = "CUSTOMER_STATUS_IN";
    static final Set<String> KNOWN = Set.of("REGISTERED", "KYC_PENDING", "KYC_VERIFIED", "KYC_REJECTED");

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Set<Phase> phases() {
        return Set.of(Phase.PRE);
    }

    @Override
    public boolean requiresPrincipal() {
        return true;
    }

    @Override
    public Params parse(JsonNode params) {
        JsonNode allowed = params.path("allowed");
        if (!allowed.isArray() || allowed.isEmpty()) {
            throw new IllegalArgumentException("'allowed' must be a non-empty array of statuses");
        }
        Set<String> statuses = new LinkedHashSet<>();
        for (JsonNode value : allowed) {
            String status = value.asString("");
            if (!KNOWN.contains(status)) {
                throw new IllegalArgumentException("unknown customer status '" + status + "'");
            }
            statuses.add(status);
        }
        return new Params(Set.copyOf(statuses));
    }

    @Override
    public void apply(GatewayExchange exchange, Params params) {
        Optional<CustomerContext> current = exchange.customer();
        if (current.isEmpty() || !params.allowed().contains(current.get().status())) {
            // The cached context can be up to 30 s old (KYC completes asynchronously), so confirm
            // with Customer Service before refusing: a refusal must never rest on stale data.
            current = customers.resolveFresh(exchange.requirePrincipal().userId());
            exchange.replaceCustomer(current);
        }
        CustomerContext customer = current
                .orElseThrow(() -> GatewayException.of(BffErrorCode.CUSTOMER_NOT_REGISTERED));
        if (!params.allowed().contains(customer.status())) {
            throw GatewayException.of(BffErrorCode.CUSTOMER_STATUS_NOT_ALLOWED,
                    Map.of("currentStatus", customer.status(), "allowedStatuses", params.allowed()));
        }
    }

    public record Params(Set<String> allowed) {
    }
}
