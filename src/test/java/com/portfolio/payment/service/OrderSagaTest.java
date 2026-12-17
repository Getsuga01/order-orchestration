package com.portfolio.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.order.domain.Order;
import com.portfolio.order.domain.OrderRepository;
import com.portfolio.payment.domain.PaymentRepository;
import io.micrometer.tracing.Tracer;

/**
 * Unit test for {@link OrderSaga}.
 *
 * <p>Verifies that a payment failure compensates the order (status CANCELLED) and
 * releases inventory, and that compensation is idempotent.
 */
@ExtendWith(MockitoExtension.class)
class OrderSagaTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentService paymentService;

    @Mock
    private InventoryClient inventoryClient;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Mock
    private Tracer tracer;

    private ObjectMapper objectMapper;
    private OrderSaga saga;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        saga = new OrderSaga(orderRepository, paymentRepository, paymentService, inventoryClient, kafkaTemplate, objectMapper, tracer);
    }

    @Test
    void saga_compensatesOrderOnPaymentFailure() throws Exception {
        UUID orderId = UUID.randomUUID();
        Order order = new Order(orderId, "key-1", new BigDecimal("100.00"), "SKU-001", 2);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

        saga.handle(new PaymentFailed(orderId, "insufficient_funds", null, "trace-123", "span-456"));

        assertThat(order.getStatus()).isEqualTo(Order.Status.CANCELLED);
        verify(orderRepository).save(order);
        verify(inventoryClient).release(orderId);

        ArgumentCaptor<String> topicCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(topicCaptor.capture(), keyCaptor.capture(), payloadCaptor.capture());
        assertThat(topicCaptor.getValue()).isEqualTo("payments.failed");
        assertThat(keyCaptor.getValue()).isEqualTo(orderId.toString());
        PaymentFailed failed = objectMapper.readValue(payloadCaptor.getValue(), PaymentFailed.class);
        assertThat(failed.orderId()).isEqualTo(orderId);
        assertThat(failed.reason()).isEqualTo("insufficient_funds");
        assertThat(failed.traceId()).isEqualTo("trace-123");
        assertThat(failed.spanId()).isEqualTo("span-456");
    }

    @Test
    void saga_isIdempotentWhenOrderAlreadyCancelled() {
        UUID orderId = UUID.randomUUID();
        Order order = new Order(orderId, "key-1", new BigDecimal("100.00"), "SKU-001", 2);
        order.setStatus(Order.Status.CANCELLED);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

        saga.handle(new PaymentFailed(orderId, "anything", null, "trace-123", "span-456"));

        assertThat(order.getStatus()).isEqualTo(Order.Status.CANCELLED);
        verify(orderRepository, never()).save(any());
        verify(inventoryClient, never()).release(any());
        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void saga_onOrderCreated_paymentFailureCancelsOrderAndReleasesInventory() {
        UUID orderId = UUID.randomUUID();
        Order order = new Order(orderId, "key-1", new BigDecimal("100.00"), "SKU-001", 2);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        doThrow(new PaymentException("insufficient_funds"))
                .when(paymentService).charge(orderId, new BigDecimal("100.00"));

        saga.handle(new OrderCreated(orderId, "key-1", new BigDecimal("100.00"), "CREATED", "SKU-001", 2, "trace-123", "span-456"));

        assertThat(order.getStatus()).isEqualTo(Order.Status.CANCELLED);
        verify(inventoryClient).release(orderId);
        verify(kafkaTemplate).send(eq("payments.failed"), eq(orderId.toString()), anyString());
    }
}