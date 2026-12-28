package com.ecommerce.project.payload;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * What a guest's order would cost. Only the country, because that is all
 * shipping and VAT depend on: the total has to be on screen before the visitor
 * has finished typing an address, let alone a valid one.
 */
public record GuestOrderPreviewDTO(String country, @NotEmpty List<@Valid CartItemDTO> items) {
}
