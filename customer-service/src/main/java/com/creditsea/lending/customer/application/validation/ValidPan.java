package com.creditsea.lending.customer.application.validation;

import com.creditsea.lending.customer.domain.Pan;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** PAN in the format AAAAA9999A (case-insensitive; stored upper-case). Null is left to {@code @NotBlank}. */
@Documented
@Constraint(validatedBy = ValidPan.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidPan {

    String message() default "must be a valid PAN in the format AAAAA9999A";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidPan, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || Pan.isValid(value);
        }
    }
}
