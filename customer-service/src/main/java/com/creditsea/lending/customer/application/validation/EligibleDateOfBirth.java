package com.creditsea.lending.customer.application.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/**
 * A date of birth in ISO format (yyyy-MM-dd) giving an age between {@link #minAge()} and
 * {@link #maxAge()} inclusive, measured in India time. Age 65 is eligible until the 66th birthday.
 * Null is left to {@code @NotBlank}.
 */
@Documented
@Constraint(validatedBy = EligibleDateOfBirth.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface EligibleDateOfBirth {

    String message() default "must be a valid date (yyyy-MM-dd) for an applicant aged {minAge} to {maxAge}";

    int minAge() default 18;

    int maxAge() default 65;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    /** Spring creates validators as beans, so the application clock is injected (and tests can fix it). */
    class Validator implements ConstraintValidator<EligibleDateOfBirth, String> {

        private final Clock clock;
        private int minAge;
        private int maxAge;

        public Validator(Clock clock) {
            this.clock = clock;
        }

        @Override
        public void initialize(EligibleDateOfBirth annotation) {
            this.minAge = annotation.minAge();
            this.maxAge = annotation.maxAge();
        }

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            LocalDate dob;
            try {
                dob = LocalDate.parse(value.trim());
            } catch (DateTimeParseException e) {
                return false;
            }
            LocalDate today = LocalDate.now(clock.withZone(INDIA));
            if (dob.isAfter(today)) {
                return false;
            }
            int age = Period.between(dob, today).getYears();
            return age >= minAge && age <= maxAge;
        }
    }
}
