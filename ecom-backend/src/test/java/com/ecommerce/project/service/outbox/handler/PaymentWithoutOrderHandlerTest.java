package com.ecommerce.project.service.outbox.handler;

import com.ecommerce.project.model.Payment;
import com.ecommerce.project.repository.PaymentRepository;
import com.ecommerce.project.service.NotificationService;
import com.ecommerce.project.service.outbox.OutboxPayloadCodec;
import com.ecommerce.project.service.outbox.payload.PaymentWithoutOrderOutboxPayload;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentWithoutOrderHandler")
class PaymentWithoutOrderHandlerTest {

    @Mock private PaymentRepository paymentRepository;
    @Mock private NotificationService notificationService;
    @Mock private OutboxPayloadCodec payloadCodec;
    @InjectMocks private PaymentWithoutOrderHandler handler;

    @BeforeEach
    void setUp() {
        when(payloadCodec.deserialize("{}", PaymentWithoutOrderOutboxPayload.class)).thenReturn(
                new PaymentWithoutOrderOutboxPayload("pi_1", new BigDecimal("84.99"), "usd"));
    }

    @Test
    @DisplayName("stays silent when the order was placed meanwhile")
    void orderArrived() {
        when(paymentRepository.findByPgPaymentId("pi_1")).thenReturn(Optional.of(new Payment()));

        handler.handle("{}");

        verifyNoInteractions(notificationService);
    }

    @Test
    @DisplayName("tells the admins which payment has no order, and how much it was")
    void orderNeverCame() {
        when(paymentRepository.findByPgPaymentId("pi_1")).thenReturn(Optional.empty());

        handler.handle("{}");

        verify(notificationService).notifyAdmins(any(),
                argThat(message -> message.contains("84.99 USD") && message.contains("pi_1")),
                any(), isNull());
    }
}
