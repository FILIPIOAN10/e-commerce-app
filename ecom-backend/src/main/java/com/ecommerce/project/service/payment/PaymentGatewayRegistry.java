package com.ecommerce.project.service.payment;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Picks the {@link PaymentGateway} that should verify a given {@link PaymentAttempt}.
 * <p>
 * Spring injects every {@code PaymentGateway} bean into the constructor, so adding
 * a provider needs no change here. An empty result means no provider can vouch
 * for the attempt; whether that is acceptable (cash on delivery) or a refusal
 * (a payment reference nobody recognises) is the caller's decision.
 */
@Component
public class PaymentGatewayRegistry {

    private final List<PaymentGateway> gateways;

    public PaymentGatewayRegistry(List<PaymentGateway> gateways) {
        this.gateways = List.copyOf(gateways);
    }

    public Optional<PaymentGateway> select(PaymentAttempt attempt) {
        return gateways.stream()
                .filter(gateway -> gateway.supports(attempt))
                .findFirst();
    }
}
