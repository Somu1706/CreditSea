package com.creditsea.lending.auth.domain.method;

/**
 * Request metadata forwarded by the BFF, used for sessions and audit.
 *
 * @param clientIp  the end user's IP as seen by the BFF ({@code X-Client-Ip})
 * @param deviceId  app-provided device identifier ({@code X-Device-Id}), optional
 * @param userAgent the client's user agent, optional
 * @param requestId correlation id
 */
public record ClientContext(String clientIp, String deviceId, String userAgent, String requestId) {
}
