package com.ecommerce.project.service.impl;

import com.ecommerce.project.exception.APIException;
import com.ecommerce.project.exception.ResourceNotFoundException;
import com.ecommerce.project.model.*;
import com.ecommerce.project.payload.CartItemDTO;
import com.ecommerce.project.payload.GuestCheckoutRequestDTO;
import com.ecommerce.project.payload.GuestOrderPreviewDTO;
import com.ecommerce.project.payload.OrderDTO;
import com.ecommerce.project.payload.OrderResponse;
import com.ecommerce.project.payload.OrderSummaryDTO;
import com.ecommerce.project.payload.OrderTrackingDTO;
import com.ecommerce.project.repository.*;
import com.ecommerce.project.service.InventoryReservationService;
import com.ecommerce.project.service.OrderService;
import com.ecommerce.project.service.RefundService;
import com.ecommerce.project.service.order.CheckoutGuards;
import com.ecommerce.project.service.order.OrderDtoAssembler;
import com.ecommerce.project.service.order.OrderPaymentHandler;
import com.ecommerce.project.service.order.OrderStatus;
import com.ecommerce.project.service.order.event.OrderPlacedEvent;
import com.ecommerce.project.service.order.event.OrderStatusUpdatedEvent;
import com.ecommerce.project.service.currency.ConvertedAmount;
import com.ecommerce.project.service.currency.CurrencyService;
import com.ecommerce.project.service.payment.VerifiedPayment;
import com.ecommerce.project.service.stock.StockLedgerService;
import com.ecommerce.project.service.pricing.PriceBreakdown;
import com.ecommerce.project.service.pricing.PricingContext;
import com.ecommerce.project.service.pricing.PricingPipeline;
import com.ecommerce.project.util.AuthUtil;
import com.ecommerce.project.util.PaginationUtil;
import com.ecommerce.project.util.SortWhitelist;
import com.ecommerce.project.config.AppConstants;
import com.ecommerce.project.repository.CouponRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.ecommerce.project.service.pricing.Money;

@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final AddressRepository addressRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final ProductRepository productRepository;
    private final InventoryReservationService inventoryReservationService;
    private final StockLedgerService stockLedgerService;
    private final CouponRepository couponRepository;

    private final AuthUtil authUtil;
    private final PricingPipeline pricingPipeline;
    private final ApplicationEventPublisher eventPublisher;
    private final OrderDtoAssembler orderDtoAssembler;
    private final OrderPaymentHandler orderPaymentHandler;
    private final CheckoutGuards checkoutGuards;
    private final CurrencyService currencyService;
    private final RefundService refundService;


    /** Checkout in the store base currency (USD) — currency-agnostic callers and the guest path. */
    public OrderDTO placeOrder(String emailId, Long addressId, String paymentMethod, String pgName, String pgPaymentId, String pgStatus, String pgResponseMessage, List<String> couponCodes) {
        return placeOrder(emailId, addressId, paymentMethod, pgName, pgPaymentId, pgStatus, pgResponseMessage, couponCodes, null);
    }

    @Override
    @Transactional // everything in this method successfully finishes or nothing finish
    public OrderDTO placeOrder(String emailId, Long addressId, String paymentMethod, String pgName, String pgPaymentId, String pgStatus, String pgResponseMessage, List<String> couponCodes, String currencyCode) {

        Cart cart = cartRepository.findCartByEmail(emailId);
        if (cart == null) {
            throw new ResourceNotFoundException("Cart", "email", emailId);
        }

        // Saved-for-later items are excluded from cart.totalPrice, so they must be
        // excluded from order creation to prevent shipping uncharged items.
        List<CartItem> cartItems = getActiveCartItems(cart);
        checkoutGuards.requireActiveItems(cartItems);
        Address address = checkoutGuards.resolveOwnedAddress(emailId, addressId);

        Order order = new Order();
        order.setEmail(emailId);
        order.setOrderDate(LocalDate.now());
        order.setOrderStatus("Placed");
        order.setAddress(address);

        PriceBreakdown pricing = pricingPipeline.price(
                PricingContext.of(cart.getTotalPrice(), address, couponCodes));

        VerifiedPayment verifiedPayment =
                orderPaymentHandler.verify(paymentMethod, pgName, pgPaymentId, pricing.total());

        // Coupon usage is only consumed once the order is actually being placed.
        consumeCoupons(pricing.appliedCouponIds(), pricing.appliedCouponCodes());

        order.setTotalAmount(pricing.total().toBigDecimal());
        order.setDiscountAmount(pricing.discountTotal().toBigDecimal());
        order.setShippingCost(pricing.shippingTotal().toBigDecimal());
        order.setTaxAmount(pricing.taxTotal().toBigDecimal());
        order.setAppliedCoupons(String.join(",", pricing.appliedCouponCodes()));

        // Freeze the presentation currency and its rate onto the order. The
        // amounts above stay in USD — settlement is single-currency — but an
        // invoice reprinted later can reproduce exactly what the customer saw.
        ConvertedAmount checkoutCurrency = currencyService.convert(pricing.total(), currencyCode);
        order.setCurrencyCode(checkoutCurrency.currency());
        order.setExchangeRate(checkoutCurrency.rate());

        order.setPayment(orderPaymentHandler.record(order, verifiedPayment));
        Order savedOrder = orderRepository.save(order);

        List<OrderItem> orderItems = new ArrayList<>();
        // for every cart item you creat an order item
        for (CartItem cartItem : cartItems) {


            //Creating an object of order item
            OrderItem orderItem = new OrderItem();
            orderItem.setProduct(cartItem.getProduct());
            orderItem.setQuantity(cartItem.getQuantity());
            orderItem.setDiscount(cartItem.getDiscount());
            orderItem.setOrderedProductPrice(cartItem.getProductPrice());
            orderItem.setOrder(savedOrder);
            orderItems.add(orderItem);
        }

        orderItems = orderItemRepository.saveAll(orderItems);

        // Consume the Redis reservation and deduct the reserved stock in DB
        inventoryReservationService.consumeReservationsForCart(cart.getCartId());

        // Clear the cart after the reservation has been consumed
        // Single bulk delete instead of one transaction per product (was O(n) queries).
        cartItemRepository.deleteByCartIdAndSavedForLaterFalseOrNull(cart.getCartId());
        cart.setTotalPrice(BigDecimal.ZERO);
        cartRepository.save(cart);

        // Send back the order summary
        OrderDTO orderDTO = orderDtoAssembler.forPlacedOrder(savedOrder, orderItems, addressId, pricing.total().toBigDecimal());
        eventPublisher.publishEvent(new OrderPlacedEvent(emailId, savedOrder.getId(), pricing.total().toBigDecimal(), orderDTO));
        return orderDTO;
    }

    @Override
    public OrderResponse getAllOrders(Integer pageNumber, Integer pageSize, String sortBy, String sortOrder) {

        Pageable pageDetails = PaginationUtil.buildPageable(pageNumber, pageSize, sortBy, sortOrder,
                AppConstants.SORT_ORDERS_BY, SortWhitelist.ORDER);

        return orderDtoAssembler.buildOrderResponse(orderRepository.findAllIds(pageDetails));
    }

    @Override
    @Transactional
    public OrderDTO updateOrder(Long orderId, String status) {
        Order order = orderRepository.findByIdWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "orderId", orderId));

        String previousStatus = order.getOrderStatus();
        OrderStatus.assertTransitionAllowed(previousStatus, status);

        if (OrderStatus.releasesStock(previousStatus, status)) {
            restockOrderItems(order, status);
        }

        if (OrderStatus.DELIVERED.equals(status) && order.getDeliveredAt() == null) {
            order.setDeliveredAt(Instant.now());
        }
        order.setOrderStatus(status);
        orderRepository.save(order);

        // Whoever cancels (customer, admin, seller), the money goes back. Same
        // transaction, so a cancelled order cannot exist without its refund; and
        // two cancels at once cannot both queue one, because the second loses on
        // the order's @Version.
        if (OrderStatus.CANCELLED.equals(status)) {
            refundService.requestRefundForCancellation(order);
        }

        OrderDTO orderDTO = orderDtoAssembler.forStatusUpdate(order);
        eventPublisher.publishEvent(new OrderStatusUpdatedEvent(orderId, order.getEmail(), status, orderDTO));
        return orderDTO;
    }

    /**
     * Returns the stock held by an order back to inventory. Called when an order
     * moves to a stock-releasing status (Cancelled / Returned) so that cancelled
     * orders no longer silently destroy inventory.
     *
     * <p>The two routes back are recorded distinctly: goods that were never
     * dispatched are not the same event as goods a customer sent back, and a
     * ledger that called both "stock went up" would lose the difference.
     */
    private void restockOrderItems(Order order, String targetStatus) {
        if (order.getOrderItems() == null) {
            return;
        }
        StockMovementReason reason = OrderStatus.RETURNED.equals(targetStatus)
                ? StockMovementReason.RETURN
                : StockMovementReason.CANCELLATION;

        for (OrderItem item : order.getOrderItems()) {
            if (item.getProduct() == null || item.getQuantity() == null || item.getQuantity() <= 0) {
                continue;
            }
            stockLedgerService.applyAndRecord(
                    item.getProduct().getProductId(), item.getQuantity(), reason,
                    "ORDER", order.getId(), "Order moved to " + targetStatus);
        }
    }

    @Override
    public OrderResponse getAllSellerOrders(Integer pageNumber, Integer pageSize, String sortBy, String sortOrder) {
        Pageable pageDetails = PaginationUtil.buildPageable(pageNumber, pageSize, sortBy, sortOrder,
                AppConstants.SORT_ORDERS_BY, SortWhitelist.ORDER);

        User seller = authUtil.loggedInUser();

        return orderDtoAssembler.buildOrderResponse(orderRepository.findIdsBySellerId(seller.getUserId(), pageDetails));
    }

    @Override
    public OrderResponse getLoggedInUserOrders(String email, Integer pageNumber, Integer pageSize, String sortBy, String sortOrder) {
        Pageable pageDetails = PaginationUtil.buildPageable(pageNumber, pageSize, sortBy, sortOrder,
                AppConstants.SORT_ORDERS_BY, SortWhitelist.ORDER);

        return orderDtoAssembler.buildOrderResponse(orderRepository.findIdsByEmail(email, pageDetails));
    }

    @Override
    @Transactional
    public OrderDTO updateSellerOrder(Long orderId, String status) {
        Order order = orderRepository.findByIdWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "orderId", orderId));

        User current = authUtil.loggedInUser();
        boolean isAdmin = current.getRoles().stream()
                .anyMatch(r -> r.getRoleName() == AppRole.ROLE_ADMIN);
        if (!isAdmin) {
            long ownItems = order.getOrderItems().stream()
                    .map(item -> item.getProduct().getUser())
                    .filter(seller -> seller != null && seller.getUserId().equals(current.getUserId()))
                    .count();
            if (ownItems == 0) {
                throw new AccessDeniedException("You can only update orders for your own products");
            }
            // An order has one status and one payment, so there is no such thing
            // as shipping, or cancelling and refunding, one seller's part of it.
            if (ownItems < order.getOrderItems().size()) {
                throw new APIException("This order also contains products from other sellers. "
                        + "Ask an admin to update it.");
            }
        }
        return updateOrder(orderId, status);
    }

    @Override
    @Transactional
    public OrderDTO cancelOrder(Long orderId, String email) {
        // Throws if the order is not the caller's.
        String currentStatus = getOrderById(orderId, email).getOrderStatus();
        if (!OrderStatus.isAwaitingShipment(currentStatus)) {
            throw new APIException("This order can no longer be cancelled (status: " + currentStatus + ")");
        }
        return updateOrder(orderId, OrderStatus.CANCELLED);
    }

    @Override
    public OrderDTO getOrderById(Long orderId, String email) {
        Order order = orderRepository.findByIdWithDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "orderId", orderId));

        // Case-insensitive to match the comparison used when the order is placed.
        if (order.getEmail() == null || !order.getEmail().equalsIgnoreCase(email)) {
            throw new AccessDeniedException("You can only access your own orders");
        }

        return orderDtoAssembler.forDetailView(order);
    }


    @Override
    public BigDecimal calculateShippingCost(Long addressId, BigDecimal cartTotal) {
        Address address = checkoutGuards.resolveOwnedAddress(authUtil.loggedInEmail(), addressId);

        return pricingPipeline.price(PricingContext.of(cartTotal, address, List.of()))
                .shippingTotal()
                .toBigDecimal();
    }

    /** Preview priced in the store base currency (USD). */
    public OrderSummaryDTO previewOrder(String emailId, Long addressId, List<String> couponCodes) {
        return previewOrder(emailId, addressId, couponCodes, null);
    }

    @Override
    public OrderSummaryDTO previewOrder(String emailId, Long addressId, List<String> couponCodes, String currencyCode) {
        Cart cart = cartRepository.findCartByEmail(emailId);
        // A cart holding nothing but saved-for-later lines has nothing to preview:
        // checkout would reject it, so preview must agree rather than quote zero.
        List<CartItem> activeCartItems = cart == null ? null : getActiveCartItems(cart);
        checkoutGuards.requireActiveItems(activeCartItems);

        Address address = checkoutGuards.resolveOwnedAddress(emailId, addressId);

        // Reserve stock for 10 minutes (TTL) to prevent race conditions at checkout
        inventoryReservationService.reserveCartItems(cart.getCartId(), activeCartItems);

        // The pipeline is pure, so preview does not touch coupon usage counters.
        PriceBreakdown pricing = pricingPipeline.price(
                PricingContext.of(cart.getTotalPrice(), address, couponCodes));

        OrderSummaryDTO summary = toSummary(pricing, currencyCode);
        summary.setEmail(emailId);
        summary.setAddressId(addressId);
        return summary;
    }

    private OrderSummaryDTO toSummary(PriceBreakdown pricing, String currencyCode) {
        OrderSummaryDTO summary = new OrderSummaryDTO();
        summary.setSubtotal(pricing.subtotal().toBigDecimal());
        summary.setDiscountAmount(pricing.discountTotal().toBigDecimal());
        summary.setShippingCost(pricing.shippingTotal().toBigDecimal());
        summary.setTaxAmount(pricing.taxTotal().toBigDecimal());
        summary.setTotalAmount(pricing.total().toBigDecimal());
        summary.setAppliedCoupons(pricing.appliedCouponCodes());
        applyPresentationCurrency(summary, pricing, currencyCode);
        return summary;
    }

    /**
     * Fills the {@code *InCurrency} block on a preview with the customer's chosen
     * currency. Always populated: a base-currency preview mirrors the USD figures
     * at rate 1, so the storefront renders one block unconditionally. The rate is
     * read once and applied to every line so they stay internally consistent
     * (line-by-line conversion can leave subtotal - discount + ship + tax != total).
     */
    private void applyPresentationCurrency(OrderSummaryDTO summary, PriceBreakdown pricing, String currencyCode) {
        String code = currencyService.requireSupported(currencyCode);
        BigDecimal rate = currencyService.rateFor(code);
        summary.setCurrencyCode(code);
        summary.setExchangeRate(rate);
        summary.setSubtotalInCurrency(inCurrency(pricing.subtotal(), code));
        summary.setDiscountInCurrency(inCurrency(pricing.discountTotal(), code));
        summary.setShippingInCurrency(inCurrency(pricing.shippingTotal(), code));
        summary.setTaxInCurrency(inCurrency(pricing.taxTotal(), code));
        summary.setTotalInCurrency(inCurrency(pricing.total(), code));
    }

    private BigDecimal inCurrency(Money amount, String currencyCode) {
        return currencyService.convert(amount, currencyCode).amount();
    }

    @Override
    @Transactional
    public OrderDTO placeGuestOrder(GuestCheckoutRequestDTO request) {
        Address address = orderDtoAssembler.toAddress(request.getAddress());
        // Always a new row. An id in the request used to make save() a merge, and
        // a stranger's saved address was overwritten and taken off their account.
        address.setAddressId(null);
        address = addressRepository.save(address);

        List<OrderItem> orderItems = guestOrderItems(request.getItems());

        Order order = new Order();
        order.setEmail(request.getEmail());
        order.setOrderDate(LocalDate.now());
        order.setOrderStatus("Placed");
        order.setAddress(address);

        PriceBreakdown pricing = pricingPipeline.price(
                PricingContext.of(subtotalOf(orderItems), address, request.getCouponCodes()));

        VerifiedPayment verifiedPayment = orderPaymentHandler.verify(
                request.getPaymentMethod(), request.getPgName(), request.getPgPaymentId(), pricing.total());

        consumeCoupons(pricing.appliedCouponIds(), pricing.appliedCouponCodes());

        order.setTotalAmount(pricing.total().toBigDecimal());
        order.setDiscountAmount(pricing.discountTotal().toBigDecimal());
        order.setShippingCost(pricing.shippingTotal().toBigDecimal());
        order.setTaxAmount(pricing.taxTotal().toBigDecimal());
        order.setAppliedCoupons(String.join(",", pricing.appliedCouponCodes()));

        ConvertedAmount guestCurrency = currencyService.convert(pricing.total(), request.getCurrencyCode());
        order.setCurrencyCode(guestCurrency.currency());
        order.setExchangeRate(guestCurrency.rate());

        order.setPayment(orderPaymentHandler.record(order, verifiedPayment));
        Order savedOrder = orderRepository.save(order);

        orderItems.forEach(item -> item.setOrder(savedOrder));
        List<OrderItem> savedOrderItems = orderItemRepository.saveAll(orderItems);

        consumeGuestStock(savedOrderItems, savedOrder.getId());

        OrderDTO guestOrderDTO = orderDtoAssembler.forPlacedOrder(savedOrder, savedOrderItems, address.getAddressId(), pricing.total().toBigDecimal());
        eventPublisher.publishEvent(new OrderPlacedEvent(request.getEmail(), savedOrder.getId(), pricing.total().toBigDecimal(), guestOrderDTO));

        return guestOrderDTO;
    }

    /**
     * What {@link #placeGuestOrder} would charge, by the same items, prices and
     * rules. Nothing is reserved or written: anybody can call this.
     */
    @Override
    public OrderSummaryDTO previewGuestOrder(GuestOrderPreviewDTO request) {
        Address destination = new Address();
        destination.setCountry(request.country());

        PriceBreakdown pricing = pricingPipeline.price(
                PricingContext.of(subtotalOf(guestOrderItems(request.items())), destination, List.of()));
        return toSummary(pricing, null);
    }

    /**
     * Guest orders only. An order placed from an account is behind that account's
     * login, so knowing its number and the owner's email must not open it here;
     * and every miss gets the same answer, or this would say which orders exist.
     */
    @Override
    public OrderTrackingDTO trackGuestOrder(Long orderId, String email) {
        return orderRepository.findByIdWithDetails(orderId)
                .filter(order -> order.getAddress() != null && order.getAddress().getUser() == null)
                .filter(order -> order.getEmail() != null && order.getEmail().equalsIgnoreCase(email.trim()))
                .map(orderDtoAssembler::forGuestTracking)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "We could not find a guest order with this number and email."));
    }

    private List<OrderItem> guestOrderItems(List<CartItemDTO> requested) {
        if (requested == null || requested.isEmpty()) {
            throw new APIException("Cart is Empty");
        }
        List<OrderItem> orderItems = new ArrayList<>();
        for (CartItemDTO dto : requested) {
            if (dto.getQuantity() == null || dto.getQuantity() <= 0) {
                throw new APIException("Quantity must be greater than zero for product " + dto.getProductId());
            }

            Product product = productRepository.findById(dto.getProductId())
                    .orElseThrow(() -> new ResourceNotFoundException("Product", "productId", dto.getProductId()));

            if (product.getQuantity() < dto.getQuantity()) {
                throw new APIException("Insufficient stock for product: "
                        + product.getProductName()
                        + ". Available: " + product.getQuantity()
                        + ", requested: " + dto.getQuantity());
            }

            OrderItem orderItem = new OrderItem();
            orderItem.setProduct(product);
            orderItem.setQuantity(dto.getQuantity());
            orderItem.setDiscount(product.getDiscount());
            orderItem.setOrderedProductPrice(product.getSpecialPrice());
            orderItems.add(orderItem);
        }
        return orderItems;
    }

    private static Money subtotalOf(List<OrderItem> items) {
        Money subtotal = Money.ZERO;
        for (OrderItem item : items) {
            subtotal = subtotal.add(Money.of(item.getOrderedProductPrice()).times(item.getQuantity()));
        }
        return subtotal;
    }

    /**
     * Takes the stock a guest order needs, once the order exists to attribute it
     * to.
     *
     * <p>Deliberately after the order is saved rather than inside the item loop:
     * a ledger entry has to say <em>which</em> order consumed the stock, and
     * before the insert there is no id to name. Nothing is lost by waiting —
     * this is all one transaction, and the conditional update inside the ledger
     * is still the authoritative gate, so a race that slipped past the earlier
     * availability read is rejected here and takes the whole order with it.
     */
    private void consumeGuestStock(List<OrderItem> orderItems, Long orderId) {
        for (OrderItem item : orderItems) {
            Product product = item.getProduct();
            if (stockLedgerService.tryApplyAndRecord(
                    product.getProductId(), -item.getQuantity(), StockMovementReason.SALE,
                    "ORDER", orderId, "Guest checkout").isEmpty()) {
                throw new APIException("Insufficient stock for product: "
                        + product.getProductName()
                        + ". Requested: " + item.getQuantity());
            }
        }
    }

    /**
     * Atomically consumes one use of each applied coupon. The conditional UPDATE
     * enforces the usage limit in the database, so concurrent checkouts can never
     * push {@code usedCount} past {@code maxUses}. Called only when an order is
     * actually being placed — {@code previewOrder} never reaches here.
     */
    private void consumeCoupons(List<Long> couponIds, List<String> couponCodes) {
        for (int i = 0; i < couponIds.size(); i++) {
            if (couponRepository.tryConsume(couponIds.get(i)) == 0) {
                throw new APIException("Coupon usage limit reached: " + couponCodes.get(i));
            }
        }
    }
    private List<CartItem> getActiveCartItems(Cart cart) {
        if (cart.getCartItems() == null) {
            return Collections.emptyList();
        }
        return cart.getCartItems().stream()
                .filter(item -> !Boolean.TRUE.equals(item.getSavedForLater()))
                .toList();
    }

}
