package com.ecommerce.project.payload;

import java.math.BigDecimal;

/**
 * A payment waiting to be confirmed in the browser. The amount is the one on the
 * PaymentIntent itself, so the Pay button names exactly what will be charged.
 */
public record StripeCheckoutDTO(String clientSecret, BigDecimal amount, String currency) {
}
