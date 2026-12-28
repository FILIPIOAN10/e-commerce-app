package com.ecommerce.project.security;

import com.ecommerce.project.config.TestcontainersConfiguration;
import com.ecommerce.project.model.Address;
import com.ecommerce.project.model.Order;
import com.ecommerce.project.model.OrderItem;
import com.ecommerce.project.model.Payment;
import com.ecommerce.project.model.Product;
import com.ecommerce.project.model.User;
import com.ecommerce.project.repository.UserRepository;
import com.ecommerce.project.service.StripeService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Which orders a seller may move. The role check only says "is a seller"; since
 * cancelling refunds the customer, moving someone else's order moves money.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class SellerOrderAccessTest {

    /** Both seeded in data.sql; the second only borrows the role for the request. */
    private static final String SELLER = "seller1";
    private static final String OTHER_SELLER = "user1";

    @Autowired private WebApplicationContext context;
    @Autowired private EntityManager entityManager;
    @Autowired private UserRepository userRepository;
    @Autowired private PlatformTransactionManager txManager;
    /** Same mock as PaymentIntegrityFlowTest, so the two share one Spring context. */
    @MockitoBean private StripeService stripeService;

    private final String tag = "sel" + Long.toUnsignedString(System.nanoTime(), 36);
    private TransactionTemplate tx;
    private MockMvc mockMvc;
    private Long orderId;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(txManager);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void cleanUp() {
        tx.executeWithoutResult(s -> {
            sql("DELETE FROM outbox_event WHERE event_type = 'REFUND_REQUESTED' AND payload IN "
                    + "(SELECT '{\"refundId\":' || id || '}' FROM refunds WHERE order_id = " + orderId + ")");
            sql("DELETE FROM outbox_event WHERE payload LIKE '%" + tag + "%'");
            sql("DELETE FROM refunds WHERE order_id = " + orderId);
            sql("DELETE FROM order_items WHERE order_id = " + orderId);
            sql("DELETE FROM orders WHERE id = " + orderId);
            sql("DELETE FROM payments WHERE pg_payment_id = 'pi_" + tag + "'");
            sql("DELETE FROM stock_movement WHERE product_id IN (SELECT product_id FROM products WHERE product_name LIKE '" + tag + "%')");
            sql("DELETE FROM products WHERE product_name LIKE '" + tag + "%'");
            sql("DELETE FROM addresses WHERE street = '" + tag + " Street'");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"Packed", "Shipped", "Cancelled"})
    @DisplayName("a seller cannot move an order that has none of their products")
    void foreignOrderIsForbidden(String status) throws Exception {
        orderOf(OTHER_SELLER);

        assertThat(move("seller", SELLER, "SELLER", status).getStatus()).isEqualTo(403);

        assertUntouched();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Shipped", "Cancelled"})
    @DisplayName("an order shared with another seller is refused, and the seller is told why")
    void sharedOrderIsLeftToAnAdmin(String status) throws Exception {
        orderOf(SELLER, OTHER_SELLER);

        MockHttpServletResponse response = move("seller", SELLER, "SELLER", status);

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("other sellers");
        assertUntouched();
    }

    @Test
    @DisplayName("a product with no seller does not count as theirs")
    void unownedProductIsNotTheirs() throws Exception {
        orderOf((String) null);

        assertThat(move("seller", SELLER, "SELLER", "Cancelled").getStatus()).isEqualTo(403);

        assertUntouched();
    }

    @Test
    @DisplayName("a seller moves an order made only of their own products")
    void ownOrderIsAllowed() throws Exception {
        orderOf(SELLER, SELLER);

        assertThat(move("seller", SELLER, "SELLER", "Packed").getStatus()).isEqualTo(200);
        assertThat(orderStatus()).isEqualTo("Packed");

        assertThat(move("seller", SELLER, "SELLER", "Cancelled").getStatus()).isEqualTo(200);
        assertThat(refunds()).as("cancelling their own order still refunds the customer").isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "seller"})
    @DisplayName("an admin moves any order, on either endpoint")
    void adminIsNotLimited(String endpoint) throws Exception {
        orderOf(SELLER, OTHER_SELLER);

        assertThat(move(endpoint, "admin", "ADMIN", "Shipped").getStatus()).isEqualTo(200);

        assertThat(orderStatus()).isEqualTo("Shipped");
    }

    @Test
    @DisplayName("an unknown order is a 404")
    void unknownOrder() throws Exception {
        orderId = -1L;

        assertThat(move("seller", SELLER, "SELLER", "Shipped").getStatus()).isEqualTo(404);
    }

    /** A paid order with one item per name, each item's product belonging to that user. */
    private void orderOf(String... sellers) {
        List<User> owners = new ArrayList<>();
        for (String seller : sellers) {
            owners.add(seller == null ? null : userRepository.findByUserName(seller).orElseThrow());
        }
        orderId = tx.execute(s -> {
            Payment payment = new Payment("online", "pi_" + tag, "succeeded", "ok", "Stripe");
            entityManager.persist(payment);
            Address address = new Address(tag + " Street", "Fixture Building", "Bucharest", "Bucharest", "Romania", "010101");
            entityManager.persist(address);
            Order order = new Order();
            order.setEmail(tag + "@example.com");
            order.setOrderDate(LocalDate.now());
            order.setOrderStatus("Placed");
            order.setTotalAmount(new BigDecimal("100.00"));
            order.setPayment(payment);
            order.setAddress(address);
            entityManager.persist(order);
            for (User owner : owners) {
                Product product = new Product();
                product.setProductName(tag + " widget");
                product.setDescription("seller fixture");
                product.setQuantity(5);
                product.setPrice(new BigDecimal("50.00"));
                product.setDiscount(BigDecimal.ZERO);
                product.setSpecialPrice(new BigDecimal("50.00"));
                product.setUser(owner == null ? null : entityManager.getReference(User.class, owner.getUserId()));
                entityManager.persist(product);
                OrderItem item = new OrderItem();
                item.setOrder(order);
                item.setProduct(product);
                item.setQuantity(1);
                item.setDiscount(BigDecimal.ZERO);
                item.setOrderedProductPrice(new BigDecimal("50.00"));
                entityManager.persist(item);
            }
            return order.getId();
        });
    }

    private MockHttpServletResponse move(String endpoint, String username, String role, String status) throws Exception {
        return mockMvc.perform(put("/api/" + endpoint + "/orders/" + orderId + "/status")
                        .with(user(username).roles(role)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + status + "\"}"))
                .andReturn().getResponse();
    }

    private void assertUntouched() {
        assertThat(orderStatus()).isEqualTo("Placed");
        assertThat(refunds()).as("no money moves").isZero();
    }

    private String orderStatus() {
        return (String) single("SELECT order_status FROM orders WHERE id = " + orderId);
    }

    private long refunds() {
        return ((Number) single("SELECT count(*) FROM refunds WHERE order_id = " + orderId)).longValue();
    }

    private Object single(String query) {
        return tx.execute(s -> entityManager.createNativeQuery(query).getSingleResult());
    }

    private void sql(String statement) {
        entityManager.createNativeQuery(statement).executeUpdate();
    }
}
