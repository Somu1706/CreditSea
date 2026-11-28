package com.creditsea.lending.commons.security;

import com.creditsea.lending.commons.error.CommonErrorCode;
import com.creditsea.lending.commons.error.ErrorCode;
import com.creditsea.lending.commons.error.Problems;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/**
 * Writes problem bodies from the security layer (which runs before Spring MVC, so the regular
 * exception handler cannot help). Doubles as the 401 entry point and the 403 handler.
 */
public class ProblemResponseWriter {

    private final JsonMapper jsonMapper;

    public ProblemResponseWriter(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public void write(HttpServletResponse response, ErrorCode code) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(code.httpStatus());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(jsonMapper.writeValueAsString(Problems.asMap(code, code.defaultMessage())));
    }

    public AuthenticationEntryPoint entryPoint() {
        return (request, response, ex) -> write(response, CommonErrorCode.UNAUTHENTICATED_SERVICE);
    }

    public AccessDeniedHandler accessDeniedHandler() {
        return (request, response, ex) -> write(response, CommonErrorCode.FORBIDDEN_CALLER);
    }
}
