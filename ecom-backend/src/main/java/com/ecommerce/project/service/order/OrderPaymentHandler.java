package com.ecommerce.project.service.order;

import com.ecommerce.project.exception.APIException;
import com.ecommerce.project.model.Order;
import com.ecommerce.project.model.Payment;
import com.ecommerce.project.repository.PaymentRepository;
import com.ecommerce.project.service.payment.PaymentAttempt;
import com.ecommerce.project.service.payment.PaymentGateway;
import com.ecommerce.project.service.payment.PaymentGatewayRegistry;
import com.ecommerce.project.service.payment.PaymentVerification;
import com.ecommerce.project.service.payment.VerifiedPayment;
import com.ecommerce.project.service.pricing.Money;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The payment side of checkout: verify the reference, then persist the payment
 * record. Pulled out of {@code OrderServiceImpl} so it no longer carries the
 * payment repository and the gateway registry.
 */
@Component
@RequiredArgsConstructor
public class OrderPaymentHandler {

    private final PaymentRepository paymentRepository;
    private final PaymentGatewayRegistry paymentGatewayRegistry;

    /**
     * Methods collected outside any gateway. A closed list on purpose: an
     * unknown method used to mean "nothing to verify", so an order could claim
     * any payment it liked and be accepted as paid.
     */
    private static final Set<String> OFFLINE_METHODS = Set.of("cash", "cod", "cash on delivery");

    /**
     * Establishes what this order is really paid with, or refuses it. Either a
     * gateway confirms the referenced payment for the expected amount, or the
     * method is one the shop collects offline; there is no third way through.
     */
    public VerifiedPayment verify(String paymentMethod, String pgName, String pgPaymentId, Money expectedTotal) {
        PaymentAttempt attempt = new PaymentAttempt(paymentMethod, pgName, pgPaymentId, expectedTotal);
        Optional<PaymentGateway> gateway = paymentGatewayRegistry.select(attempt);

        if (!attempt.hasReference()) {
            if (gateway.isPresent() || !isOffline(paymentMethod)) {
                throw new APIException("This order has no completed payment. Please pay before placing it.");
            }
            return VerifiedPayment.offline(attempt);
        }

        // Gateway-agnostic: a payment reference may back exactly one order.
        paymentRepository.findByPgPaymentId(pgPaymentId).ifPresent(existing -> {
            throw new APIException("This payment has already been used for order "
                    + existing.getOrder().getId());
        });

        // Gateway-specific: confirm the payment succeeded for the expected amount.
        PaymentGateway confirming = gateway.orElseThrow(() ->
                new APIException("Unsupported payment method: " + paymentMethod));
        PaymentVerification result = confirming.verify(attempt);
        if (!result.verified()) {
            throw new APIException(result.reason());
        }
        return VerifiedPayment.confirmed(attempt, confirming);
    }

    private static boolean isOffline(String paymentMethod) {
        return paymentMethod != null
                && OFFLINE_METHODS.contains(paymentMethod.trim().toLowerCase(Locale.ROOT));
    }

    /** Persists the payment record for an order, from what {@link #verify} established. */
    public Payment record(Order order, VerifiedPayment verified) {
        Payment payment = new Payment(verified.method(), verified.reference(),
                verified.status().value(), verified.message(), verified.gatewayName());
        payment.setOrder(order);
        return paymentRepository.save(payment);
    }
}
