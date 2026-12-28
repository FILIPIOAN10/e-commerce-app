package com.ecommerce.project.service.payment;

/**
 * What checkout may write down about a payment, established by the server.
 * The status and gateway a client sends along are never copied here.
 *
 * @param method      the method chosen at checkout
 * @param gatewayName the gateway that confirmed the payment, {@code null} when
 *                    it is collected offline
 * @param reference   the gateway's payment id, {@code null} when offline
 * @param status      {@code SUCCEEDED} if a gateway confirmed it, {@code PENDING}
 *                    if it is still to be collected
 */
public record VerifiedPayment(String method, String gatewayName, String reference,
                              PaymentStatus status, String message) {

    static final String CONFIRMED_MESSAGE = "Payment succeeded";
    static final String OFFLINE_MESSAGE = "To be paid on delivery";

    public static VerifiedPayment confirmed(PaymentAttempt attempt, PaymentGateway gateway) {
        return new VerifiedPayment(attempt.paymentMethod(), gateway.name(), attempt.gatewayPaymentId(),
                PaymentStatus.SUCCEEDED, CONFIRMED_MESSAGE);
    }

    public static VerifiedPayment offline(PaymentAttempt attempt) {
        return new VerifiedPayment(attempt.paymentMethod(), null, null,
                PaymentStatus.PENDING, OFFLINE_MESSAGE);
    }
}
