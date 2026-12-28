package com.ecommerce.project.payload;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * An order as shown to somebody who is not signed in. Deliberately without the
 * address and the payment: an order number and an email are weak proof.
 */
public record OrderTrackingDTO(Long orderId, LocalDate orderDate, String orderStatus,
                               List<OrderItemDTO> items,
                               BigDecimal discountAmount, BigDecimal shippingCost,
                               BigDecimal taxAmount, BigDecimal totalAmount) {
}
