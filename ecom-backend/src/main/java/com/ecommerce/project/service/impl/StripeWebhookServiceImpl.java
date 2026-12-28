package com.ecommerce.project.service.impl;

import com.ecommerce.project.exception.APIException;
import com.ecommerce.project.model.Order;
import com.ecommerce.project.model.Payment;
import com.ecommerce.project.repository.PaymentRepository;
import com.ecommerce.project.repository.ProcessedWebhookEventRepository;
import com.ecommerce.project.service.DisputeService;
import com.ecommerce.project.service.OrderService;
import com.ecommerce.project.service.RefundService;
import com.ecommerce.project.service.StripeService;
import com.ecommerce.project.service.StripeWebhookService;
import com.ecommerce.project.service.order.OrderStatus;
import com.ecommerce.project.service.outbox.OutboxEventPublisher;
import com.ecommerce.project.service.outbox.OutboxEventTypes;
import com.ecommerce.project.service.outbox.payload.PaymentWithoutOrderOutboxPayload;
import com.ecommerce.project.service.payment.PaymentStatus;
import com.ecommerce.project.service.payment.StripeEventObjects;
import com.ecommerce.project.service.subscription.SubscriptionEventDispatcher;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Charge;
import com.stripe.model.Dispute;
import com.stripe.model.Event;
import com.stripe.model.PaymentIntent;
import com.stripe.model.StripeObject;
import com.stripe.net.Webhook;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Consumer;

@Slf4j
@Service
@RequiredArgsConstructor
public class StripeWebhookServiceImpl implements StripeWebhookService {

    /** How long the browser gets to place the order before a payment counts as orphaned. */
    private static final Duration ORDER_GRACE_PERIOD = Duration.ofMinutes(30);

    @Value("${stripe.webhook.secret:}")
    private String webhookSecret;

    private final ProcessedWebhookEventRepository processedWebhookEventRepository;
    private final PaymentRepository paymentRepository;
    private final OrderService orderService;
    private final RefundService refundService;
    private final DisputeService disputeService;
    private final SubscriptionEventDispatcher subscriptionEventDispatcher;
    private final OutboxEventPublisher outboxEventPublisher;

    @Override
    @Transactional
    public void handleWebhook(String payload, String signatureHeader) {
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw new APIException("Missing Stripe-Signature header");
        }

        Event event;
        try {
            event = Webhook.constructEvent(payload, signatureHeader, webhookSecret);
        } catch (SignatureVerificationException e) {
            throw new APIException("Invalid Stripe webhook signature: " + e.getMessage());
        } catch (Exception e) {
            throw new APIException("Failed to parse Stripe webhook: " + e.getMessage());
        }

        String eventId = event.getId();

        // Claim the event BEFORE processing, in the same transaction. If anything
        // below fails, the claim rolls back with it and Stripe's retry is a fresh
        // start; if this event was already handled, the claim answers 0.
        if (processedWebhookEventRepository.claim(eventId, event.getType(), payload, Instant.now()) == 0) {
            log.info("Stripe event {} already processed; skipping", eventId);
            return;
        }

        processEvent(event);

        log.info("Stripe event {} processed successfully", eventId);
    }

    private void processEvent(Event event) {
        String eventType = event.getType();

        switch (eventType) {
            case "payment_intent.succeeded" -> on(event, PaymentIntent.class, this::paymentSucceeded);
            case "payment_intent.payment_failed" -> on(event, PaymentIntent.class, this::paymentFailed);
            case "charge.refunded" -> on(event, Charge.class, charge -> {
                if (charge.getPaymentIntent() == null) {
                    return; // not a checkout payment; null would match every cash order
                }
                chargeRefunded(charge);
                refundService.reconcileFromCharge(charge);
            });

            // Chargebacks. The dispute service mirrors Stripe's lifecycle into
            // the disputes table and is idempotent / order-tolerant, so a
            // redelivered or out-of-sequence event is safe.
            case "charge.dispute.created" -> on(event, Dispute.class, disputeService::openFromStripe);
            case "charge.dispute.updated" -> on(event, Dispute.class, disputeService::syncFromStripe);
            case "charge.dispute.closed" -> on(event, Dispute.class, disputeService::closeFromStripe);

            // Subscription lifecycle (checkout completed, renewal paid/failed,
            // updated, deleted) is routed through its own Strategy registry.
            default -> subscriptionEventDispatcher.dispatch(event);
        }
    }

    private static <T extends StripeObject> void on(Event event, Class<T> type, Consumer<T> handler) {
        T object = StripeEventObjects.objectOf(event, type);
        if (object == null) {
            log.warn("Stripe event {} ({}) does not carry a {}; ignored",
                    event.getId(), event.getType(), type.getSimpleName());
            return;
        }
        handler.accept(object);
    }

    private void paymentSucceeded(PaymentIntent intent) {
        Optional<Payment> payment = paymentRepository.findByPgPaymentId(intent.getId());
        if (payment.isPresent()) {
            updateStatus(payment.get(), PaymentStatus.SUCCEEDED, "Payment succeeded");
        } else if (isOrderCheckout(intent)) {
            // Usually just early: the browser places the order after Stripe has
            // redirected it back. Look again once it has had time to.
            outboxEventPublisher.publishAfter(ORDER_GRACE_PERIOD, OutboxEventTypes.PAYMENT_WITHOUT_ORDER,
                    new PaymentWithoutOrderOutboxPayload(
                            intent.getId(), minorToDecimal(intent.getAmount()), intent.getCurrency()));
        }
    }

    private void paymentFailed(PaymentIntent intent) {
        String message = intent.getLastPaymentError() != null
                ? intent.getLastPaymentError().getMessage()
                : "Payment failed";
        paymentRepository.findByPgPaymentId(intent.getId())
                .filter(payment -> updateStatus(payment, PaymentStatus.FAILED, message))
                .map(Payment::getOrder)
                .filter(order -> OrderStatus.isAwaitingShipment(order.getOrderStatus()))
                .ifPresent(order -> orderService.updateOrder(order.getId(), OrderStatus.CANCELLED));
    }

    /**
     * Stripe sends this for every refund on the charge, with the running total;
     * {@code refunded} is true only once nothing is left. A partial refund (one
     * damaged item, a goodwill gesture) says nothing about the order itself.
     */
    private void chargeRefunded(Charge charge) {
        paymentRepository.findByPgPaymentId(charge.getPaymentIntent()).ifPresentOrElse(payment -> {
            payment.setRefundedAmount(payment.getRefundedAmount().max(minorToDecimal(charge.getAmountRefunded())));
            if (Boolean.TRUE.equals(charge.getRefunded())) {
                updateStatus(payment, PaymentStatus.REFUNDED, "Payment refunded");
                closeRefundedOrder(payment.getOrder());
            } else {
                updateStatus(payment, PaymentStatus.PARTIALLY_REFUNDED, "Payment partially refunded");
            }
        }, () -> log.warn("Refund on Stripe payment {} which has no order here", charge.getPaymentIntent()));
    }

    /**
     * Asks the state machine before moving the order instead of trying and
     * catching: an exception thrown by the {@code @Transactional updateOrder}
     * dooms this transaction even when caught, and Stripe would get a 500.
     */
    private void closeRefundedOrder(Order order) {
        if (order == null) {
            return;
        }
        if (OrderStatus.isAwaitingShipment(order.getOrderStatus())) {
            // Refunded in the Stripe dashboard before it was packed off: do not
            // ship it, and put the goods back on the shelf.
            orderService.updateOrder(order.getId(), OrderStatus.CANCELLED);
            orderService.updateOrder(order.getId(), OrderStatus.REFUNDED);
        } else if (OrderStatus.canTransition(order.getOrderStatus(), OrderStatus.REFUNDED)) {
            orderService.updateOrder(order.getId(), OrderStatus.REFUNDED);
        } else {
            // The parcel is out, or this is the echo of a return we refunded.
            log.info("Payment for order {} is fully refunded; the order stays {}",
                    order.getId(), order.getOrderStatus());
        }
    }

    /** @return false when the stored status is further along than this event. */
    private boolean updateStatus(Payment payment, PaymentStatus status, String message) {
        if (!status.supersedes(payment.getPgStatus())) {
            log.info("Ignored late '{}' for payment {}, already '{}'",
                    status.value(), payment.getPaymentId(), payment.getPgStatus());
            return false;
        }
        payment.setPgStatus(status.value());
        payment.setPgResponseMessage(message);
        paymentRepository.save(payment);
        log.info("Payment {} is now {}", payment.getPaymentId(), status.value());
        return true;
    }

    private static boolean isOrderCheckout(PaymentIntent intent) {
        return intent.getMetadata() != null && StripeService.SOURCE_ORDER_CHECKOUT.equals(
                intent.getMetadata().get(StripeService.METADATA_SOURCE));
    }

    private static BigDecimal minorToDecimal(Long minorUnits) {
        return minorUnits == null ? BigDecimal.ZERO : BigDecimal.valueOf(minorUnits, 2);
    }
}
