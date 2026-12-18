package com.mindreflect.auth.registration;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

@Target(FIELD)
@Retention(RUNTIME)
@Constraint(validatedBy = RegistrationPassword.Validator.class)
public @interface RegistrationPassword {

    String message() default "Enter a valid password.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<RegistrationPassword, String> {

        private static final int MAX_BYTES = 72;
        private static final Pattern REQUIRED_CHARACTERS =
                Pattern.compile("(?s)(?=.*\\p{Lu})(?=.*\\p{Ll})(?=.*\\p{Nd})(?=.*[\\p{P}\\p{S}]).*");

        @Override
        public boolean isValid(String password, ConstraintValidatorContext context) {
            if (password == null || password.isBlank()) {
                return true;
            }
            if (!StandardCharsets.UTF_8.newEncoder().canEncode(password)) {
                return reject(context, "Use valid Unicode characters.");
            }
            if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
                return reject(context, "Use no more than 72 UTF-8 bytes.");
            }
            if (password.codePointCount(0, password.length()) < 8) {
                return reject(context, "Use at least 8 characters.");
            }
            if (!REQUIRED_CHARACTERS.matcher(password).matches()) {
                return reject(context, "Include an uppercase letter, a lowercase letter, a digit, and a special character.");
            }
            return true;
        }

        private boolean reject(ConstraintValidatorContext context, String message) {
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(message).addConstraintViolation();
            return false;
        }
    }
}
