package com.creditsea.lending.auth.domain.method;

import com.creditsea.lending.auth.domain.model.AuthMethodConfig;

/**
 * Everything a method needs besides the request payload: its configuration row and who is calling.
 */
public record AuthMethodContext(AuthMethodConfig config, ClientContext client) {
}
