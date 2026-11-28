package com.creditsea.lending.auth.api;

import com.creditsea.lending.auth.domain.method.ClientContext;
import com.creditsea.lending.commons.web.RequestIds;
import jakarta.servlet.http.HttpServletRequest;

/** Builds the {@link ClientContext} from the headers the BFF forwards. */
final class ClientContextResolver {

    static final String CLIENT_IP = "X-Client-Ip";
    static final String DEVICE_ID = "X-Device-Id";

    private ClientContextResolver() {
    }

    static ClientContext from(HttpServletRequest request) {
        return new ClientContext(
                truncate(request.getHeader(CLIENT_IP), 45),
                truncate(request.getHeader(DEVICE_ID), 100),
                truncate(request.getHeader("User-Agent"), 255),
                RequestIds.current());
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
