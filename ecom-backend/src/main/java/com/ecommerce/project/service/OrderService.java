package com.ecommerce.project.service;

import com.ecommerce.project.payload.GuestCheckoutRequestDTO;
import com.ecommerce.project.payload.GuestOrderPreviewDTO;
import com.ecommerce.project.payload.OrderDTO;
import com.ecommerce.project.payload.OrderResponse;
import com.ecommerce.project.payload.OrderSummaryDTO;
import com.ecommerce.project.payload.OrderTrackingDTO;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

public interface OrderService {

    /**
     * {@code pgStatus} and {@code pgResponseMessage} come from the browser and are
     * ignored: the payment is recorded from what its gateway confirms.
     */
    @Transactional
    OrderDTO placeOrder(String emailId, Long addressId, String paymentMethod, String pgName, String pgPaymentId, String pgStatus, String pgResponseMessage, List<String> couponCodes, String currencyCode);

    OrderSummaryDTO previewOrder(String emailId, Long addressId, List<String> couponCodes, String currencyCode);

    BigDecimal calculateShippingCost(Long addressId, BigDecimal cartTotal);

    OrderDTO placeGuestOrder(GuestCheckoutRequestDTO request);

    OrderSummaryDTO previewGuestOrder(GuestOrderPreviewDTO request);

    OrderTrackingDTO trackGuestOrder(Long orderId, String email);

    OrderResponse getAllOrders(Integer pageNumber, Integer pageSize, String sortBy, String sortOrder);

    OrderDTO updateOrder( Long orderId, String status);

    /**
     * {@link #updateOrder} on behalf of the logged-in seller, who may only move
     * orders made up entirely of their own products. Admins are not limited.
     */
    OrderDTO updateSellerOrder(Long orderId, String status);

    /**
     * The customer calls off their own order. Refused once the parcel has left;
     * from there the way back is a return.
     */
    OrderDTO cancelOrder(Long orderId, String email);

    OrderResponse getAllSellerOrders(Integer pageNumber, Integer pageSize, String sortBy, String sortOrder);
    OrderResponse getLoggedInUserOrders(String email, Integer pageNumber, Integer pageSize, String sortBy, String sortOrder);

    OrderDTO getOrderById(Long orderId, String email);

}
