package com.creditsea.lending.bff.gateway;

import com.creditsea.lending.bff.envelope.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Single entry point for the whole public API. There is deliberately no per-endpoint code: every
 * {@code /v1/**} request is matched against the route table loaded from bff_db.
 */
@RestController
public class GatewayController {

    private final GatewayService gateway;

    public GatewayController(GatewayService gateway) {
        this.gateway = gateway;
    }

    @RequestMapping("/v1/**")
    public ResponseEntity<ApiResponse> handle(HttpServletRequest request, @RequestBody(required = false) byte[] body) {
        return gateway.handle(request, body);
    }
}
