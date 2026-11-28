package com.creditsea.lending.commons.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares which services may call an internal endpoint. Put it on the controller class, and
 * override it on a method that needs a narrower list.
 *
 * <pre>
 * &#64;InternalApi(callers = "bff")
 * class CustomerInternalController {
 *     &#64;InternalApi(callers = "kyc-service")   // PII: only KYC may read it
 *     &#64;GetMapping("/internal/customers/{id}/kyc-profile") ...
 * }
 * </pre>
 *
 * <p>Internal handlers <b>without</b> this annotation are refused with 403 (deny by default), so a
 * new endpoint is never accidentally open to every service.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface InternalApi {

    /** Service names allowed to call, matching their {@code platform.service-auth.service-name}. */
    String[] callers();
}
