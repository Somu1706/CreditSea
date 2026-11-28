package com.creditsea.lending.bff.proxy;

import java.util.Map;

/** A downstream service's answer, as received. */
public record DownstreamResult(String serviceCode, int status, byte[] body, String contentType,
                               Map<String, String> headers) {

    public boolean isSuccess() {
        return status >= 200 && status < 300;
    }

    public boolean isJson() {
        return contentType != null && contentType.contains("json") && body.length > 0;
    }
}
