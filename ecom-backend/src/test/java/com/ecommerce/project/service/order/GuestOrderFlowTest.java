package com.ecommerce.project.service.order;

import com.ecommerce.project.config.TestcontainersConfiguration;
import com.ecommerce.project.model.Address;
import com.ecommerce.project.model.Product;
import com.ecommerce.project.model.User;
import com.ecommerce.project.service.StripeService;
import com.jayway.jsonpath.JsonPath;
import com.stripe.model.PaymentIntent;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Buying without an account: the price shown, the order placed, and finding it again. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
@DisplayName("Orders without an account")
class GuestOrderFlowTest {

    /** Seeded in data.sql. */
    private static final String USER = "user1";
    private static final AtomicInteger IP = new AtomicInteger();

    @Autowired private WebApplicationContext context;
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager txManager;

    @MockitoBean private StripeService stripeService;

    private final String tag = "guest" + Long.toUnsignedString(System.nanoTime(), 36);
    private final String email = tag + "@example.com";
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
            product.setDescription("guest fixture");
            product.setQuantity(50);
            product.setPrice(new BigDecimal("20.00"));
            product.setDiscount(BigDecimal.ZERO);
            product.setSpecialPrice(new BigDecimal("20.00"));
            entityManager.persist(product);
            return product.getProductId();
        });
    }

    @AfterEach
    void cleanUp() {
        tx.executeWithoutResult(s -> {
            for (Long id : orderIds) {
                sql("DELETE FROM outbox_event WHERE payload LIKE '%\"orderId\":" + id + ",%'");
                sql("DELETE FROM invoices WHERE order_id = " + id);
                sql("DELETE FROM order_items WHERE order_id = " + id);
                Number paymentId = (Number) entityManager.createNativeQuery(
                        "SELECT payment_id FROM orders WHERE id = " + id).getSingleResult();
                sql("DELETE FROM orders WHERE id = " + id);
                sql("DELETE FROM payments WHERE payment_id = " + paymentId);
            }
            sql("DELETE FROM stock_movement WHERE product_id = " + productId);
            sql("DELETE FROM products WHERE product_id = " + productId);
            sql("DELETE FROM addresses WHERE street LIKE '" + tag + "%'");
        });
    }

    @ParameterizedTest(name = "{0}, {1} pieces")
    @CsvSource({"Romania, 1", "Romania, 6", "Germany, 2", "Atlantis, 1"})
    @DisplayName("the previewed total is the one the order is placed with")
    void previewAgreesWithTheOrder(String country, int quantity) throws Exception {
        MockHttpServletResponse preview = preview(country, quantity);
        assertThat(preview.getStatus()).isEqualTo(200);

        MockHttpServletResponse order = placeOrder(country, quantity, null);
        assertThat(order.getStatus()).isEqualTo(201);

        for (String amount : List.of("totalAmount", "shippingCost", "taxAmount")) {
            assertThat(number(preview, amount)).as(amount).isEqualByComparingTo(number(order, amount));
        }
        assertThat(number(preview, "totalAmount"))
                .isEqualByComparingTo(number(preview, "subtotal")
                        .add(number(preview, "shippingCost")).add(number(preview, "taxAmount")));
    }

    @Test
    @DisplayName("a preview writes nothing and holds no stock")
    void previewHasNoSideEffects() throws Exception {
        preview("Romania", 6);

        assertThat(count("SELECT quantity FROM products WHERE product_id = " + productId)).isEqualTo(50);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE product_id = " + productId)).isZero();
    }

    @Test
    @DisplayName("a preview of more than is in stock is refused with the reason")
    void previewReportsMissingStock() throws Exception {
        MockHttpServletResponse response = preview("Romania", 51);

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("Insufficient stock");
    }

    @Test
    @DisplayName("a guest finds their order by its number and email, without the address or the payment")
    void guestTracksTheirOrder() throws Exception {
        long orderId = placedOrderId();

        MockHttpServletResponse response = track(orderId, " " + email.toUpperCase() + " ");

        assertThat(response.getStatus()).isEqualTo(200);
        String body = response.getContentAsString();
        assertThat((String) JsonPath.read(body, "$.orderStatus")).isEqualTo("Placed");
        assertThat((String) JsonPath.read(body, "$.items[0].product.productName")).isEqualTo(tag + " widget");
        assertThat(body).doesNotContain("address", "payment", tag + "@", "Street");
    }

    @Test
    @DisplayName("a wrong email and a number that does not exist get the same answer")
    void missesAreIndistinguishable() throws Exception {
        MockHttpServletResponse wrongEmail = track(placedOrderId(), "someone@example.com");
        MockHttpServletResponse noSuchOrder = track(999_999_999L, email);

        assertThat(wrongEmail.getStatus()).isEqualTo(404);
        assertThat(noSuchOrder.getStatus()).isEqualTo(404);
        assertThat(wrongEmail.getContentAsString()).isEqualTo(noSuchOrder.getContentAsString());
    }

    @Test
    @DisplayName("an order placed from an account stays behind that account's login")
    void accountOrdersAreNotPublic() throws Exception {
        long orderId = placedOrderId();
        assertThat(track(orderId, email).getStatus()).isEqualTo(200);

        tx.executeWithoutResult(s -> sql("UPDATE addresses SET user_id = " + userId()
                + " WHERE address_id = (SELECT address_id FROM orders WHERE id = " + orderId + ")"));

        assertThat(track(orderId, email).getStatus()).isEqualTo(404);
    }

    @ParameterizedTest(name = "through {0}")
    @ValueSource(strings = {"guest checkout", "the address book"})
    @DisplayName("an address id in the request cannot take over somebody else's address")
    void foreignAddressIsNotOverwritten(String route) throws Exception {
        Long victims = tx.execute(s -> {
            Address address = new Address();
            address.setStreet(tag + " Victim");
            address.setBuildingName("Victim Building");
            address.setCity("Bucharest");
            address.setState("Bucharest");
            address.setCountry("Romania");
            address.setPincode("010101");
            address.setUser(entityManager.createQuery("SELECT u FROM User u WHERE u.userName = 'admin'", User.class)
                    .getSingleResult());
            entityManager.persist(address);
            return address.getAddressId();
        });

        MockHttpServletResponse response = "guest checkout".equals(route)
                ? placeOrder("Romania", 1, victims)
                : send(post("/api/addresses").with(user(USER)), address("Romania", victims));
        assertThat(response.getStatus()).isEqualTo(201);

        assertThat(count("SELECT count(*) FROM addresses a JOIN users u ON u.user_id = a.user_id "
                + "WHERE a.address_id = " + victims + " AND a.street = '" + tag + " Victim' "
                + "AND u.username = 'admin'")).as("still the owner's, unchanged").isEqualTo(1);
    }

    @Test
    @DisplayName("a malformed guest order is a 400, not a server error")
    void malformedOrdersAreRejected() throws Exception {
        assertThat(send(post("/api/public/orders/guest"),
                "{\"email\":\"" + email + "\",\"paymentMethod\":\"Cash on Delivery\",\"items\":[{\"productId\":1,\"quantity\":1}]}")
                .getStatus()).as("no address").isEqualTo(400);
        assertThat(send(post("/api/public/orders/guest/preview"),
                "{\"country\":\"Romania\",\"items\":[{\"quantity\":1}]}")
                .getStatus()).as("no product").isEqualTo(400);
    }

    @Test
    @DisplayName("the Stripe step is told the amount of the payment itself")
    void stripeStepCarriesTheChargedAmount() throws Exception {
        PaymentIntent intent = mock(PaymentIntent.class);
        when(intent.getClientSecret()).thenReturn("pi_1_secret_2");
        when(intent.getAmount()).thenReturn(12345L);
        when(stripeService.paymentIntent(any())).thenReturn(intent);

        MockHttpServletResponse response = send(post("/api/order/stripe-client-secret").with(user(USER)),
                "{\"email\": \"user1@example.com\"}");

        assertThat(response.getStatus()).isEqualTo(201);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.clientSecret")).isEqualTo("pi_1_secret_2");
        assertThat(number(response, "amount")).isEqualByComparingTo("123.45");
    }

    // -- helpers ---------------------------------------------------------------

    private MockHttpServletResponse preview(String country, int quantity) throws Exception {
        return send(post("/api/public/orders/guest/preview"), """
                {"country": "%s", "items": [{"productId": %d, "quantity": %d}]}
                """.formatted(country, productId, quantity));
    }

    private MockHttpServletResponse placeOrder(String country, int quantity, Long addressId) throws Exception {
        MockHttpServletResponse response = send(post("/api/public/orders/guest"), """
                {"email": "%s", "paymentMethod": "Cash on Delivery",
                 "items": [{"productId": %d, "quantity": %d}], "address": %s}
                """.formatted(email, productId, quantity, address(country, addressId)));
        if (response.getStatus() == 201) {
            orderIds.add(number(response, "orderId").longValue());
        }
        return response;
    }

    private long placedOrderId() throws Exception {
        assertThat(placeOrder("Romania", 1, null).getStatus()).isEqualTo(201);
        return orderIds.getLast();
    }

    private MockHttpServletResponse track(long orderId, String as) throws Exception {
        return send(post("/api/public/orders/track"),
                "{\"orderId\": " + orderId + ", \"email\": \"" + as + "\"}");
    }

    private String address(String country, Long id) {
        return """
                {"addressId": %s, "street": "%s Street", "buildingName": "Fixture Building", "city": "Bucharest",
                 "state": "Bucharest", "country": "%s", "pincode": "010101"}""".formatted(id, tag, country);
    }

    /** Each call from its own address, so that the per-visitor limits stay out of it. */
    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mockMvc.perform(request.with(csrf())
                        .with(r -> {
                            r.setRemoteAddr("10.8.0." + IP.incrementAndGet());
                            return r;
                        })
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
    }

    private static BigDecimal number(MockHttpServletResponse response, String field) throws Exception {
        return new BigDecimal(JsonPath.read(response.getContentAsString(), "$." + field).toString());
    }

    private long userId() {
        return count("SELECT user_id FROM users WHERE username = '" + USER + "'");
    }

    private long count(String query) {
        return tx.execute(s -> ((Number) entityManager.createNativeQuery(query).getSingleResult()).longValue());
    }

    private void sql(String statement) {
        entityManager.createNativeQuery(statement).executeUpdate();
    }
}
