package com.ecommerce.project.payload;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** How somebody without an account proves an order is theirs. */
public record GuestOrderLookupDTO(@NotNull Long orderId, @NotBlank String email) {
}
