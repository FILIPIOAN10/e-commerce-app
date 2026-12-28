package com.ecommerce.project.service.payment;

import com.ecommerce.project.config.TestcontainersConfiguration;
import com.ecommerce.project.model.Address;
import com.ecommerce.project.model.Order;
import com.ecommerce.project.model.OrderItem;
import com.ecommerce.project.model.Payment;
import com.ecommerce.project.model.Product;
import com.ecommerce.project.service.StripeService;
import com.jayway.jsonpath.JsonPath;
import com.stripe.Stripe;
import com.stripe.model.PaymentIntent;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The money path through the real security chain, transactions and Postgres:
 * an order is only "paid" when Stripe says so, cancelling a paid order sends the
 * money back, and a Stripe event is applied once and never lost.
 *
 * <p>Deliberately not Mockito-only. The webhook's rollback-only bug lived for
 * months under green service tests, because a mocked repository has no
 * transaction to poison.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class PaymentIntegrityFlowTest {

    /** {@code stripe.webhook.secret} in application-test.properties. */
    private static final String WEBHOOK_SECRET = "whsec_dummy";
    /** Seeded in data.sql. */
    private static final String USER = "user1";
    private static final String USER_EMAIL = "user1@example.com";
    private static final AtomicInteger IP = new AtomicInteger();

    @Autowired private WebApplicationContext context;
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager txManager;

    @MockitoBean private StripeService stripeService;

    private final String tag = "pay" + Long.toUnsignedString(System.nanoTime(), 36);
    private final String intentId = "pi_" + tag;
    private final List<Long> orderIds = new ArrayList<>();
    private TransactionTemplate tx;
    private MockMvc mockMvc;
    private Long productId;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(txManager);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        productId = tx.execute(s -> {
            Product product = new Product();
            product.setProductName(tag + " widget");
            product.setDescription("payment fixture");
            product.setQuantity(8);
            product.setPrice(new BigDecimal("100.00"));
            product.setDiscount(BigDecimal.ZERO);
            product.setSpecialPrice(new BigDecimal("100.00"));
            entityManager.persist(product);
            return product.getProductId();
        });
    }

    @AfterEach
    void cleanUp() {
        tx.executeWithoutResult(s -> {
            sql("DELETE FROM outbox_event WHERE payload LIKE '%" + tag + "%'");
            sql("DELETE FROM processed_webhook_events WHERE event_id LIKE 'evt_" + tag + "%'");
            for (Long id : orderIds) {
                sql("DELETE FROM outbox_event WHERE event_type = 'REFUND_REQUESTED' AND payload IN "
                        + "(SELECT '{\"refundId\":' || id || '}' FROM refunds WHERE order_id = " + id + ")");
                sql("DELETE FROM outbox_event WHERE payload LIKE '%\"orderId\":" + id + ",%' OR payload LIKE '%\"orderId\":" + id + "}%'");
                sql("DELETE FROM refunds WHERE order_id = " + id);
                sql("DELETE FROM invoices WHERE order_id = " + id);
                sql("DELETE FROM order_items WHERE order_id = " + id);
                Number paymentId = (Number) entityManager.createNativeQuery(
                        "SELECT payment_id FROM orders WHERE id = " + id).getSingleResult();
                sql("DELETE FROM orders WHERE id = " + id);
                sql("DELETE FROM payments WHERE payment_id = " + paymentId);
            }
            sql("DELETE FROM stock_movement WHERE product_id = " + productId);
            sql("DELETE FROM products WHERE product_id = " + productId);
            sql("DELETE FROM addresses WHERE street = '" + tag + " Street'");
        });
    }

    // ── checkout ────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "method={0}, gateway={1}, reference={2}")
    @CsvSource(nullValues = "-", value = {
            "Stripe, Stripe, -",
            "Stripe, Stripe, ''",
            "online, -,      -",
            "card,   Other,  made-up-id",
            "PayPal, PayPal, made-up-id",
            "Cash on Delivery, Other, made-up-id",
    })
    @DisplayName("an order that claims to be paid, without a payment a gateway confirms, is refused")
    void unverifiedPaymentIsRefused(String method, String gateway, String reference) throws Exception {
        MockHttpServletResponse response = guestOrder(method, gateway, reference, "succeeded");

        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(400);
        assertThat(count("SELECT count(*) FROM orders WHERE email = '" + tag + "@example.com'")).isZero();
        assertThat(stock()).as("a refused order takes no stock").isEqualTo(8);
    }

    @Test
    @DisplayName("cash on delivery still works, and is recorded as unpaid whatever the client says")
    void cashOnDeliveryIsRecordedAsPending() throws Exception {
        MockHttpServletResponse response = guestOrder("Cash on Delivery", null, null, "succeeded");

        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        assertThat(paymentStatus(orderIds.getFirst())).isEqualTo("pending");
    }

    @Test
    @DisplayName("a payment Stripe confirms is recorded from Stripe's answer, not the client's")
    void confirmedPaymentIsRecordedAsSucceeded() throws Exception {
        PaymentIntent intent = Mockito.mock(PaymentIntent.class);
        when(intent.getStatus()).thenReturn("succeeded");
        when(intent.getAmount()).thenReturn(20000L);
        when(intent.getCurrency()).thenReturn("usd");
        when(stripeService.retrievePaymentIntent(intentId)).thenReturn(intent);

        MockHttpServletResponse response = guestOrder("online", null, intentId, "nonsense");

        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        assertThat(paymentStatus(orderIds.getFirst())).isEqualTo("succeeded");
        assertThat(text("SELECT p.pg_name FROM payments p JOIN orders o ON o.payment_id = p.payment_id WHERE o.id = "
                + orderIds.getFirst())).isEqualToIgnoringCase("stripe");
    }

    // ── cancellation ────────────────────────────────────────────────────────

    @ParameterizedTest
    @ValueSource(strings = {"Placed", "Packed"})
    @DisplayName("a customer cancelling a paid order gets one refund queued for the full amount")
    void cancellingAPaidOrderQueuesTheRefund(String status) throws Exception {
        Long orderId = paidOrder(status);

        assertThat(cancel(orderId).getStatus()).isEqualTo(200);

        assertThat(orderStatus(orderId)).isEqualTo("Cancelled");
        assertThat(stock()).isEqualTo(10);
        assertThat(refunds(orderId)).containsExactly("PENDING 200.00");
        assertThat(queuedRefunds(orderId)).isEqualTo(1);

        assertThat(cancel(orderId).getStatus()).as("a second cancel is refused").isEqualTo(400);
        assertThat(queuedRefunds(orderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("two cancels at the same moment queue one refund and put the stock back once")
    void simultaneousCancelsRefundOnce() throws Exception {
        Long orderId = paidOrder("Placed");

        List<Integer> statuses = atTheSameTime(() -> cancel(orderId).getStatus());

        assertThat(statuses).filteredOn(status -> status == 200).hasSize(1);
        assertThat(statuses).allMatch(status -> status < 500);
        assertThat(refunds(orderId)).containsExactly("PENDING 200.00");
        assertThat(stock()).isEqualTo(10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Shipped", "Delivered"})
    @DisplayName("a customer cannot cancel an order that has already left")
    void shippedOrderCannotBeCancelledByTheCustomer(String status) throws Exception {
        Long orderId = paidOrder(status);

        assertThat(cancel(orderId).getStatus()).isEqualTo(400);

        assertThat(orderStatus(orderId)).isEqualTo(status);
        assertThat(stock()).as("the goods are with the courier, not on the shelf").isEqualTo(8);
        assertThat(refunds(orderId)).isEmpty();
    }

    @Test
    @DisplayName("an admin cancelling a paid order refunds it too")
    void adminCancellationRefunds() throws Exception {
        Long orderId = paidOrder("Placed");

        MockHttpServletResponse response = mockMvc.perform(put("/api/admin/orders/" + orderId + "/status")
                        .with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"Cancelled\"}"))
                .andReturn().getResponse();

        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        assertThat(refunds(orderId)).containsExactly("PENDING 200.00");
    }

    @Test
    @DisplayName("cancelling a cash-on-delivery order queues nothing")
    void cancellingCashOnDeliveryRefundsNothing() throws Exception {
        Long orderId = order("Placed", new Payment("Cash on Delivery", null, "pending", null, null));

        assertThat(cancel(orderId).getStatus()).isEqualTo(200);

        assertThat(refunds(orderId)).isEmpty();
    }

    @Test
    @DisplayName("after a partial refund, cancelling returns only what is left")
    void cancellingAfterAPartialRefundReturnsTheRest() throws Exception {
        Long orderId = paidOrder("Placed");
        assertThat(deliver("1", "charge.refunded", charge(3000, false))).isEqualTo(200);

        assertThat(cancel(orderId).getStatus()).isEqualTo(200);

        assertThat(refunds(orderId)).containsExactly("PENDING 170.00");
    }

    // ── webhook ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the same event delivered twice answers 200 twice and is applied once")
    void duplicateEventIsAcknowledged() throws Exception {
        Long orderId = paidOrder("Cancelled");

        assertThat(deliver("1", "charge.refunded", charge(20000, true))).isEqualTo(200);
        assertThat(deliver("1", "charge.refunded", charge(20000, true))).isEqualTo(200);

        assertThat(orderStatus(orderId)).isEqualTo("Refunded");
        assertThat(count("SELECT count(*) FROM processed_webhook_events WHERE event_id = 'evt_" + tag + "1'")).isEqualTo(1);
    }

    @Test
    @DisplayName("the same event delivered several times at once is applied once and always answers 200")
    void simultaneousDuplicatesAreAppliedOnce() throws Exception {
        Long orderId = paidOrder("Placed");

        List<Integer> statuses = atTheSameTime(() -> deliver("1", "charge.refunded", charge(20000, true)));

        assertThat(statuses).containsOnly(200);
        assertThat(orderStatus(orderId)).isEqualTo("Refunded");
        assertThat(stock()).isEqualTo(10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Placed", "Packed"})
    @DisplayName("a full refund made in the Stripe dashboard stops an unshipped order and frees its stock")
    void dashboardRefundOfAnUnshippedOrder(String status) throws Exception {
        Long orderId = paidOrder(status);

        assertThat(deliver("1", "charge.refunded", charge(20000, true))).isEqualTo(200);

        assertThat(paymentStatus(orderId)).isEqualTo("refunded");
        assertThat(orderStatus(orderId)).isEqualTo("Refunded");
        assertThat(stock()).isEqualTo(10);
        assertThat(refunds(orderId)).as("the money is already back; do not refund it again").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Shipped", "Delivered", "Return Requested"})
    @DisplayName("a full refund once the goods have left is recorded on the payment and leaves the order alone")
    void dashboardRefundOfAShippedOrder(String status) throws Exception {
        Long orderId = paidOrder(status);

        assertThat(deliver("1", "charge.refunded", charge(20000, true))).isEqualTo(200);

        assertThat(paymentStatus(orderId)).isEqualTo("refunded");
        assertThat(orderStatus(orderId)).isEqualTo(status);
        assertThat(stock()).isEqualTo(8);
    }

    @Test
    @DisplayName("a partial refund does not turn the whole order into a refunded one")
    void partialRefundLeavesTheOrderOpen() throws Exception {
        Long orderId = paidOrder("Placed");

        assertThat(deliver("1", "charge.refunded", charge(100, false))).isEqualTo(200);

        assertThat(paymentStatus(orderId)).isEqualTo("partially_refunded");
        assertThat(orderStatus(orderId)).isEqualTo("Placed");
    }

    @Test
    @DisplayName("an event sent under another Stripe API version is still applied")
    void otherApiVersionIsApplied() throws Exception {
        Long orderId = paidOrder("Cancelled");

        assertThat(deliver("1", "charge.refunded", "2020-08-27", charge(20000, true))).isEqualTo(200);

        assertThat(paymentStatus(orderId)).isEqualTo("refunded");
    }

    @Test
    @DisplayName("a late payment_failed from an earlier attempt does not cancel an order that was paid")
    void lateFailureDoesNotCancelAPaidOrder() throws Exception {
        Long orderId = paidOrder("Placed");

        assertThat(deliver("1", "payment_intent.payment_failed", intent("requires_payment_method", true))).isEqualTo(200);

        assertThat(paymentStatus(orderId)).isEqualTo("succeeded");
        assertThat(orderStatus(orderId)).isEqualTo("Placed");
    }

    @Test
    @DisplayName("a checkout payment with no order yet leaves a check behind, due later")
    void paymentWithoutOrderIsWatched() throws Exception {
        assertThat(deliver("1", "payment_intent.succeeded", intent("succeeded", true))).isEqualTo(200);

        assertThat(count("SELECT count(*) FROM outbox_event WHERE event_type = 'PAYMENT_WITHOUT_ORDER' "
                + "AND payload LIKE '%" + intentId + "%' AND next_attempt_at > now() + interval '5 minutes'")).isEqualTo(1);
    }

    @Test
    @DisplayName("a payment that is not a shop checkout (a subscription invoice) is not watched")
    void foreignPaymentIsNotWatched() throws Exception {
        assertThat(deliver("1", "payment_intent.succeeded", intent("succeeded", false))).isEqualTo(200);

        assertThat(count("SELECT count(*) FROM outbox_event WHERE payload LIKE '%" + intentId + "%'")).isZero();
    }

    @Test
    @DisplayName("a refunded charge with no payment intent does not touch cash orders")
    void refundWithoutPaymentIntentIsIgnored() throws Exception {
        Long orderId = order("Placed", new Payment("Cash on Delivery", null, "pending", null, null));

        assertThat(deliver("1", "charge.refunded", """
                {"id": "ch_%s", "object": "charge", "amount": 100, "amount_refunded": 100, "refunded": true}
                """.formatted(tag))).isEqualTo(200);

        assertThat(paymentStatus(orderId)).isEqualTo("pending");
        assertThat(orderStatus(orderId)).isEqualTo("Placed");
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private MockHttpServletResponse guestOrder(String method, String gateway, String reference, String status) throws Exception {
        String body = """
                {"email": "%s@example.com", "paymentMethod": "%s", "pgName": %s, "pgPaymentId": %s, "pgStatus": "%s",
                 "items": [{"productId": %d, "quantity": 2}],
                 "address": {"street": "%s Street", "buildingName": "Fixture Building", "city": "Bucharest",
                             "state": "Bucharest", "country": "Romania", "pincode": "010101"}}
                """.formatted(tag, method, json(gateway), json(reference), status, productId, tag);
        MockHttpServletResponse response = mockMvc.perform(post("/api/public/orders/guest").with(csrf())
                        // Guest checkout is rate-limited per IP; each call is another guest.
                        .with(request -> {
                            request.setRemoteAddr("10.9.0." + IP.incrementAndGet());
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
        if (response.getStatus() == 201) {
            orderIds.add(((Number) JsonPath.read(response.getContentAsString(), "$.orderId")).longValue());
        }
        return response;
    }

    private static List<Integer> atTheSameTime(Callable<Integer> request) throws Exception {
        int callers = 4;
        CyclicBarrier start = new CyclicBarrier(callers);
        try (ExecutorService pool = Executors.newFixedThreadPool(callers)) {
            List<Future<Integer>> answers = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                answers.add(pool.submit(() -> {
                    start.await();
                    return request.call();
                }));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> answer : answers) {
                statuses.add(answer.get());
            }
            return statuses;
        }
    }

    private static String json(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private Long paidOrder(String status) {
        return order(status, new Payment("online", intentId, "succeeded", "ok", "Stripe"));
    }

    /** Two of the product at 100.00 each; the shelf count (8) is what is left after the sale. */
    private Long order(String status, Payment payment) {
        Long id = tx.execute(s -> {
            entityManager.persist(payment);
            Order order = new Order();
            order.setEmail(USER_EMAIL);
            order.setOrderDate(LocalDate.now());
            order.setOrderStatus(status);
            order.setTotalAmount(new BigDecimal("200.00"));
            order.setPayment(payment);
            Address address = new Address(tag + " Street", "Fixture Building", "Bucharest", "Bucharest", "Romania", "010101");
            entityManager.persist(address);
            order.setAddress(address);
            entityManager.persist(order);

            OrderItem item = new OrderItem();
            item.setOrder(order);
            item.setProduct(entityManager.find(Product.class, productId));
            item.setQuantity(2);
            item.setDiscount(BigDecimal.ZERO);
            item.setOrderedProductPrice(new BigDecimal("100.00"));
            entityManager.persist(item);
            return order.getId();
        });
        orderIds.add(id);
        return id;
    }

    private MockHttpServletResponse cancel(Long orderId) throws Exception {
        return mockMvc.perform(put("/api/orders/" + orderId + "/cancel").with(user(USER).roles("USER")).with(csrf()))
                .andReturn().getResponse();
    }

    private String charge(long refundedCents, boolean full) {
        return """
                {"id": "ch_%s", "object": "charge", "amount": 20000, "amount_refunded": %d, "refunded": %s, "payment_intent": "%s"}
                """.formatted(tag, refundedCents, full, intentId);
    }

    private String intent(String status, boolean fromCheckout) {
        return """
                {"id": "%s", "object": "payment_intent", "amount": 20000, "currency": "usd", "status": "%s", "metadata": {%s}}
                """.formatted(intentId, status, fromCheckout ? "\"source\": \"order_checkout\"" : "");
    }

    private int deliver(String suffix, String type, String object) throws Exception {
        return deliver(suffix, type, Stripe.API_VERSION, object);
    }

    /** Signs and posts an event the way Stripe does: no cookie, no CSRF token. */
    private int deliver(String suffix, String type, String apiVersion, String object) throws Exception {
        String payload = """
                {"id": "evt_%s%s", "object": "event", "api_version": "%s", "type": "%s", "data": {"object": %s}}
                """.formatted(tag, suffix, apiVersion, type, object);
        long timestamp = System.currentTimeMillis() / 1000;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(
                mac.doFinal((timestamp + "." + payload).getBytes(StandardCharsets.UTF_8)));
        return mockMvc.perform(post("/api/public/webhooks/stripe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", "t=" + timestamp + ",v1=" + signature)
                        .content(payload))
                .andReturn().getResponse().getStatus();
    }

    private void sql(String statement) {
        entityManager.createNativeQuery(statement).executeUpdate();
    }

    private Object single(String query) {
        return tx.execute(s -> entityManager.createNativeQuery(query).getSingleResult());
    }

    private String text(String query) {
        return (String) single(query);
    }

    private long count(String query) {
        return ((Number) single(query)).longValue();
    }

    private int stock() {
        return ((Number) single("SELECT quantity FROM products WHERE product_id = " + productId)).intValue();
    }

    private String orderStatus(Long orderId) {
        return text("SELECT order_status FROM orders WHERE id = " + orderId);
    }

    private String paymentStatus(Long orderId) {
        return text("SELECT p.pg_status FROM payments p JOIN orders o ON o.payment_id = p.payment_id WHERE o.id = " + orderId);
    }

    @SuppressWarnings("unchecked")
    private List<String> refunds(Long orderId) {
        return tx.execute(s -> entityManager.createNativeQuery(
                "SELECT status || ' ' || amount FROM refunds WHERE order_id = " + orderId).getResultList());
    }

    private long queuedRefunds(Long orderId) {
        return count("SELECT count(*) FROM outbox_event WHERE event_type = 'REFUND_REQUESTED' AND payload IN "
                + "(SELECT '{\"refundId\":' || id || '}' FROM refunds WHERE order_id = " + orderId + ")");
    }
}
