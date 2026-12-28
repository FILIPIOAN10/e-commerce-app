package com.ecommerce.project.payload.request;

import jakarta.validation.constraints.NotNull;

/** The current code from the authenticator app, as proof that the caller holds it. */
public record TwoFactorCodeRequest(
        @NotNull(message = "Verification code is required")
        Integer code) {
}
