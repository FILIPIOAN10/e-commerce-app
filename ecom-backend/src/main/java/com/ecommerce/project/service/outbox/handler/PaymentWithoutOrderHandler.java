package com.ecommerce.project.service.outbox.handler;

import com.ecommerce.project.repository.PaymentRepository;
import com.ecommerce.project.service.NotificationService;
import com.ecommerce.project.service.outbox.OutboxEventTypes;
import com.ecommerce.project.service.outbox.OutboxHandler;
import com.ecommerce.project.service.outbox.OutboxPayloadCodec;
import com.ecommerce.project.service.outbox.payload.PaymentWithoutOrderOutboxPayload;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

/**
 * Alerts the admins to money taken for an order that was never placed.
 *
 * <p>The browser places the order after Stripe has charged the card, so a tab
 * closed in between leaves a paid customer with nothing. The webhook usually
 * arrives before the order does, which is why this check runs later and is
 * silent when the order has shown up meanwhile. It alerts rather than refunds:
 * whether to refund or to place the order is a person's decision.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentWithoutOrderHandler implements OutboxHandler {

    private final PaymentRepository paymentRepository;
    private final NotificationService notificationService;
    private final OutboxPayloadCodec payloadCodec;

    @Override
    public String eventType() {
        return OutboxEventTypes.PAYMENT_WITHOUT_ORDER;
    }

    @Override
    @Transactional
    public void handle(String payload) {
        PaymentWithoutOrderOutboxPayload data =
                payloadCodec.deserialize(payload, PaymentWithoutOrderOutboxPayload.class);
        if (paymentRepository.findByPgPaymentId(data.paymentIntentId()).isPresent()) {
            return;
        }

        notificationService.notifyAdmins("Payment without an order",
                String.format("Stripe took %s %s (%s) but no order was placed for it. Refund it in Stripe or contact the customer.",
                        data.amount(), data.currency().toUpperCase(Locale.ROOT), data.paymentIntentId()),
                "PAYMENT_WITHOUT_ORDER", null);
        log.warn("Stripe payment {} has no order", data.paymentIntentId());
    }
}
