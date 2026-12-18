package com.mindreflect.consent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

record ConsentUpdate(
        @NotNull(message = "Choose a consent type.") ConsentType consentType,
        @NotNull(message = "Specify whether consent is granted.") Boolean granted,
        @NotBlank(message = "Specify the policy version.")
        @Size(max = 30)
        @Pattern(regexp = "[0-9]+(\\.[0-9]+){1,3}", message = "Use a valid policy version.") String policyVersion
) {
}
