package com.ecommerce.project.service.outbox.payload;

import java.math.BigDecimal;

/** Outbox payload for {@code PAYMENT_WITHOUT_ORDER}: the checkout payment to look for an order for. */
public record PaymentWithoutOrderOutboxPayload(String paymentIntentId, BigDecimal amount, String currency) {
}
