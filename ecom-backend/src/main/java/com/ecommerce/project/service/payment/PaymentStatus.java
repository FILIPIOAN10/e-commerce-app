package com.ecommerce.project.service.payment;

import com.ecommerce.project.service.order.OrderStatus;

import java.util.Arrays;
import java.util.Optional;

/**
 * Payment gateway status, kept deliberately separate from {@link OrderStatus}.
 * <p>
 * Both used to be plain {@code String}s, which allowed a payment status to be
 * compared against an order status. {@code OrderStatus.REFUNDED.equals("refunded")}
 * compiled happily and was always {@code false}, so refunds silently never
 * transitioned the order. Modelling them as distinct types makes that class of
 * bug impossible to express.
 * <p>
 * Declared in the order a payment moves through them, which is what
 * {@link #supersedes} compares: Stripe does not deliver events in order.
 */
public enum PaymentStatus {

    /** Nothing collected yet: cash on delivery. */
    PENDING("pending"),
    FAILED("failed"),
    SUCCEEDED("succeeded"),
    PARTIALLY_REFUNDED("partially_refunded"),
    REFUNDED("refunded");

    private final String value;

    PaymentStatus(String value) {
        this.value = value;
    }

    /** The value persisted in {@code payment.pg_status}. */
    public String value() {
        return value;
    }

    public static Optional<PaymentStatus> of(String value) {
        return Arrays.stream(values()).filter(status -> status.value.equals(value)).findFirst();
    }

    /**
     * Whether an event reporting this status may overwrite the stored one. A
     * card declined on the first try and accepted on the second produces a
     * {@code payment_failed} that can arrive after the order was paid, and it
     * must not undo the payment. An unknown stored value is always replaced.
     */
    public boolean supersedes(String storedValue) {
        return of(storedValue).map(stored -> compareTo(stored) >= 0).orElse(true);
    }
}
