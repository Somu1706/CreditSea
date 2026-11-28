package com.creditsea.lending.bff.proxy;

import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.envelope.GatewayException;
import com.creditsea.lending.bff.routing.ErrorMapper;
import com.creditsea.lending.commons.error.FieldViolation;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns downstream answers into public ones. A success becomes {@code data}; an error (an RFC 9457
 * problem from our services) becomes a {@link GatewayException} with its stable code, client-safe
 * message, field errors and extras, after the configured error mapping. A 500, or anything that
 * is not a problem body, becomes a generic 502: internal details never pass through.
 */
@Component
public class ResponseTranslator {

    private static final Set<String> PROBLEM_FIELDS = Set.of("type", "title", "status", "detail", "instance", "code",
            "requestId", "errors");

    private final JsonMapper json;

    public ResponseTranslator(JsonMapper json) {
        this.json = json;
    }

    public JsonNode data(DownstreamResult result) {
        if (!result.isJson()) {
            return null;
        }
        try {
            return json.readTree(result.body());
        } catch (JacksonException e) {
            throw GatewayException.of(BffErrorCode.DOWNSTREAM_ERROR);
        }
    }

    public GatewayException error(DownstreamResult result, ErrorMapper mapper) {
        JsonNode problem = parse(result);
        if (problem == null || !problem.hasNonNull("code")) {
            return GatewayException.of(result.status() == 503 ? BffErrorCode.DOWNSTREAM_UNAVAILABLE : BffErrorCode.DOWNSTREAM_ERROR);
        }
        String code = problem.get("code").asString();
        String message = problem.path("detail").asString(null);
        int status = result.status();

        List<FieldViolation> details = new ArrayList<>();
        problem.path("errors").forEach(e -> details.add(new FieldViolation(e.path("field").asString(null),
                e.path("message").asString(null))));
        Map<String, Object> context = new LinkedHashMap<>();
        for (var property : problem.properties()) {
            if (!PROBLEM_FIELDS.contains(property.getKey())) {
                context.put(property.getKey(), json.treeToValue(property.getValue(), Object.class));
            }
        }

        var mapped = mapper.map(result.serviceCode(), code);
        if (mapped.isPresent()) {
            code = mapped.get().publicCode();
            status = mapped.get().httpStatus();
            if (mapped.get().publicMessage() != null) {
                message = mapped.get().publicMessage();
            }
        } else if (status == 500) {
            return GatewayException.of(BffErrorCode.DOWNSTREAM_ERROR);
        }

        Map<String, String> headers = new LinkedHashMap<>(result.headers());
        headers.remove("ETag");
        return new GatewayException(status, code, message, details, context, headers);
    }

    private JsonNode parse(DownstreamResult result) {
        if (!result.isJson()) {
            return null;
        }
        try {
            JsonNode node = json.readTree(result.body());
            return node.isObject() ? node : null;
        } catch (JacksonException e) {
            return null;
        }
    }
}
