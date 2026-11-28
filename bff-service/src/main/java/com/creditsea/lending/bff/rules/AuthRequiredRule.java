package com.creditsea.lending.bff.rules;

import com.creditsea.lending.bff.context.TokenAuthenticator;
import com.creditsea.lending.bff.gateway.GatewayExchange;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.Set;

/** {@code AUTH_REQUIRED}: the request must carry a valid access token for an active session. Params: {@code {}}. */
@Component
public class AuthRequiredRule implements RouteRule<Void> {

    public static final String TYPE = "AUTH_REQUIRED";

    private final TokenAuthenticator authenticator;

    public AuthRequiredRule(TokenAuthenticator authenticator) {
        this.authenticator = authenticator;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Set<Phase> phases() {
        return Set.of(Phase.PRE);
    }

    @Override
    public Void parse(JsonNode params) {
        if (params != null && params.isObject() && !params.isEmpty()) {
            throw new IllegalArgumentException("AUTH_REQUIRED takes no parameters");
        }
        return null;
    }

    @Override
    public void apply(GatewayExchange exchange, Void params) {
        exchange.authenticate(authenticator.authenticate(exchange.header("Authorization")));
    }
}
