package com.ecommerce.project.service.impl;

import com.ecommerce.project.exception.APIException;
import com.ecommerce.project.model.Order;
import com.ecommerce.project.model.Payment;
import com.ecommerce.project.model.Refund;
import com.ecommerce.project.model.RefundStatus;
import com.ecommerce.project.model.ReturnRequest;
import com.ecommerce.project.repository.PaymentRepository;
import com.ecommerce.project.repository.RefundRepository;
import com.ecommerce.project.service.NotificationService;
import com.ecommerce.project.service.RefundService;
import com.ecommerce.project.service.outbox.OutboxEventPublisher;
import com.ecommerce.project.service.outbox.OutboxEventTypes;
import com.ecommerce.project.service.outbox.payload.RefundOutboxPayload;
import com.ecommerce.project.service.payment.PaymentStatus;
import com.stripe.model.Charge;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Set;

/**
 * Owns the {@code refunds} record and the two paths that write it: the outbox
 * side effect that calls Stripe (enqueued here, run by {@code RefundHandler}) and
 * the {@code charge.refunded} webhook reconciliation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefundServiceImpl implements RefundService {

    /** {@code payment.pg_name} values that mean a Stripe card charge we can refund via the API. */
    private static final Set<String> STRIPE_PG_NAMES = Set.of("Stripe", "stripe", "STRIPE");

    private final RefundRepository refundRepository;
    private final PaymentRepository paymentRepository;
    private final OutboxEventPublisher outboxEventPublisher;
    private final NotificationService notificationService;

    @Value("${app.refunds.enabled:true}")
    private boolean enabled;

    @Override
    public void requestRefundForReturn(ReturnRequest returnRequest, Order order) {
        if (!enabled) {
            log.info("Automated refunds disabled — return {} left for a manual refund", returnRequest.getId());
            return;
        }

        Payment payment = order.getPayment();
        if (!isStripeCharge(payment)) {
            log.info("Return {} settles a non-card payment ({}) — no Stripe refund to issue",
                    returnRequest.getId(), payment != null ? payment.getPgName() : "none");
            return;
        }

        // The unique index uk_refunds_return is the physical guarantee; this
        // check is what keeps the common cases (double-click, the tracking sweep
        // firing twice, a retried request) from poisoning the caller's
        // transaction with a duplicate-key violation at commit.
        if (refundRepository.existsByReturnId(returnRequest.getId())) {
            throw new APIException("A refund for this return has already been requested");
        }

        BigDecimal amount = returnRequest.getRefundAmount() != null
                ? returnRequest.getRefundAmount()
                : order.getTotalAmount();

        Refund refund = queue(returnRequest.getId(), order, amount);
        log.info("Refund {} ({}) queued for return {}", refund.getId(), amount, returnRequest.getId());
    }

    @Override
    public void requestRefundForCancellation(Order order) {
        Payment payment = order.getPayment();
        if (!isStripeCharge(payment)) {
            return;
        }
        PaymentStatus status = PaymentStatus.of(payment.getPgStatus()).orElse(PaymentStatus.SUCCEEDED);
        if (status == PaymentStatus.FAILED || status == PaymentStatus.REFUNDED) {
            return; // Stripe holds no money for this order
        }
        BigDecimal amount = order.getTotalAmount().subtract(payment.getRefundedAmount());
        if (amount.signum() <= 0) {
            return;
        }

        if (!enabled) {
            // A customer can cancel with no admin involved, so nobody would know.
            notificationService.notifyAdmins("Refund needs attention",
                    String.format("Order #%d was cancelled and automated refunds are off. Refund $%s in Stripe.",
                            order.getId(), amount),
                    "REFUND_FAILED", order.getId());
            return;
        }

        Refund refund = queue(null, order, amount);
        log.info("Refund {} ({}) queued for cancelled order {}", refund.getId(), amount, order.getId());
    }

    private Refund queue(Long returnId, Order order, BigDecimal amount) {
        Refund refund = refundRepository.save(Refund.pendingFor(
                returnId, order.getId(), order.getPayment().getPgPaymentId(), amount));
        outboxEventPublisher.publish(OutboxEventTypes.REFUND_REQUESTED, new RefundOutboxPayload(refund.getId()));
        return refund;
    }

    private static boolean isStripeCharge(Payment payment) {
        return payment != null
                && payment.getPgPaymentId() != null && !payment.getPgPaymentId().isBlank()
                && STRIPE_PG_NAMES.contains(String.valueOf(payment.getPgName()));
    }

    @Override
    public void reconcileFromCharge(Charge charge) {
        if (charge.getRefunds() == null || charge.getRefunds().getData() == null
                || charge.getRefunds().getData().isEmpty()) {
            // The event did not expand the refund list — nothing to reconcile
            // here. The outbox handler is the authoritative writer of the id.
            return;
        }

        String paymentIntentId = charge.getPaymentIntent();
        Long orderId = paymentRepository.findByPgPaymentId(paymentIntentId)
                .map(p -> p.getOrder() != null ? p.getOrder().getId() : null)
                .orElse(null);
        for (com.stripe.model.Refund stripeRefund : charge.getRefunds().getData()) {
            if (refundRepository.findByStripeRefundId(stripeRefund.getId()).isPresent()) {
                continue; // already recorded by one of the two paths
            }

            BigDecimal amount = BigDecimal.valueOf(stripeRefund.getAmount()).movePointLeft(2);
            Refund refund = refundRepository
                    .findByPaymentIntentIdAndStatus(paymentIntentId, RefundStatus.PENDING).stream()
                    // Ours only if the amount agrees. A small refund made by hand
                    // must not settle the full one still waiting in the outbox,
                    // or the customer never gets the rest.
                    .filter(pending -> pending.getAmount().compareTo(amount) == 0)
                    .findFirst()
                    // No in-flight refund: this was done straight in the Stripe
                    // dashboard. Record it so the two paths still converge.
                    .orElseGet(() -> Refund.pendingFor(null, orderId, paymentIntentId, amount));
            if (refund.getOrderId() == null) {
                log.info("Stripe refund {} belongs to no order here; not recorded", stripeRefund.getId());
                continue;
            }

            // If the outbox handler records the same id at this very moment,
            // uk_refunds_stripe_id fails the webhook's transaction and Stripe's
            // retry finds the row above. Catching it here would not help: the
            // transaction is already rollback-only.
            refund.markSucceeded(stripeRefund.getId());
            refundRepository.save(refund);
            log.info("Reconciled refund {} from charge.refunded (stripe id {})",
                    refund.getId(), stripeRefund.getId());
        }
    }
}
