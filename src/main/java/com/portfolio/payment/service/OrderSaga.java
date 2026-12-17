package com.portfolio.payment.service;

import io.micrometer.tracing.Tracer;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.inventory.consumer.OrderCancelled;
import com.portfolio.order.domain.Order;
import com.portfolio.order.domain.OrderRepository;
import com.portfolio.payment.domain.Payment;
import com.portfolio.payment.domain.PaymentRepository;

/**
 * Orchestrates the order-to-payment saga.
 *
 * <p>Consumes {@link OrderCreated} events (from the order outbox via Kafka). On success
 * it publishes {@link PaymentCompleted} and marks the order PAID. On failure it publishes
 * {@link PaymentFailed} and compensates: the order is marked CANCELLED and inventory is
 * released.
 *
 * <p>Trace context is propagated via W3C traceparent headers and included in event payloads.
 */
@Service
public class OrderSaga {

    private static final String PAYMENTS_COMPLETED_TOPIC = "payments.completed";
    private static final String PAYMENTS_FAILED_TOPIC = "payments.failed";
    private static final String ORDERS_CANCELLED_TOPIC = "orders.cancelled";

    private static final Logger log = LoggerFactory.getLogger(OrderSaga.class);

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentService paymentService;
    private final InventoryClient inventoryClient;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;

    public OrderSaga(OrderRepository orderRepository,
                     PaymentRepository paymentRepository,
                     PaymentService paymentService,
                     InventoryClient inventoryClient,
                     KafkaTemplate<String, String> kafkaTemplate,
                     ObjectMapper objectMapper,
                     Tracer tracer) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.paymentService = paymentService;
        this.inventoryClient = inventoryClient;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.tracer = tracer;
    }

    /**
     * Kafka listener entry point for {@code OrderCreated} events. Poison-pill messages
     * are logged and swallowed so a malformed payload never crashes the consumer.
     *
     * @param payload JSON event payload
     * @param traceparent W3C traceparent header for trace propagation
     */
    @KafkaListener(topics = "orders.created", groupId = "order-orchestration", containerFactory = "kafkaListenerContainerFactory")
    public void onOrderCreated(String payload,
                               @Header(KafkaHeaders.RECEIVED_HEADERS) org.springframework.messaging.MessageHeaders headers,
                               org.springframework.kafka.support.Acknowledgment ack) {
        try {
            String traceparent = headers.get("traceparent", String.class);
            OrderCreated event = objectMapper.readValue(payload, OrderCreated.class);
            // If event doesn't have trace context, extract from header
            if ((event.traceId() == null || event.traceId().isEmpty()) && traceparent != null) {
                String traceId = extractTraceId(traceparent);
                String spanId = extractSpanId(traceparent);
                event = new OrderCreated(event.orderId(), event.idempotencyKey(), event.total(), event.status(),
                        event.sku(), event.quantity(), traceId, spanId);
            }
            handle(event);
            ack.acknowledge();
        } catch (Exception ex) {
            log.error("Failed to process OrderCreated event: {}", payload, ex);
            // For poison pills (malformed JSON), acknowledge to prevent retry loop
            if (ex instanceof com.fasterxml.jackson.core.JsonProcessingException) {
                ack.acknowledge();
            }
        }
    }

    /**
     * Orchestrates payment for a newly created order.
     *
     * <p>On success the order is marked PAID and {@link PaymentCompleted} is published.
     * On failure {@link PaymentFailed} is published and the order is compensated
     * (cancelled + inventory released).
     */
    @Transactional
    public void handle(OrderCreated event) {
        String traceId = event.traceId() != null ? event.traceId() : getCurrentTraceId();
        String spanId = event.spanId() != null ? event.spanId() : getCurrentSpanId();

        Order order = orderRepository.findById(event.orderId())
                .orElseThrow(() -> new IllegalArgumentException("Unknown order " + event.orderId()));

        try {
            Payment payment = paymentService.charge(order.getId(), event.total());
            order.setStatus(Order.Status.PAID);
            orderRepository.save(order);
            String payload = objectMapper.writeValueAsString(
                    new PaymentCompleted(order.getId(), payment.getId(), traceId, spanId));
            kafkaTemplate.send(PAYMENTS_COMPLETED_TOPIC, order.getId().toString(), payload);
            log.info("Order {} paid via payment {} (traceId={})", order.getId(), payment.getId(), traceId);
        } catch (Exception ex) {
            fail(order, ex.getMessage(), traceId, spanId);
        }
    }

    /**
     * Compensation handler for {@link PaymentFailed}. Cancels the order, releases
     * inventory, and republishes PaymentFailed. Idempotent: an already cancelled order
     * is left as-is.
     */
    @Transactional
    public void handle(PaymentFailed event) {
        String traceId = event.traceId() != null ? event.traceId() : getCurrentTraceId();
        String spanId = event.spanId() != null ? event.spanId() : getCurrentSpanId();

        Order order = orderRepository.findById(event.orderId())
                .orElseThrow(() -> new IllegalArgumentException("Unknown order " + event.orderId()));
        if (order.getStatus() == Order.Status.CANCELLED) {
            return; // already compensated
        }
        fail(order, event.reason(), traceId, spanId);
    }

    private void fail(Order order, String reason, String traceId, String spanId) {
        order.setStatus(Order.Status.CANCELLED);
        orderRepository.save(order);
        if (inventoryClient != null) {
            inventoryClient.release(order.getId());
        }
        try {
            String payload = objectMapper.writeValueAsString(
                    new PaymentFailed(order.getId(), reason, null, traceId, spanId));
            kafkaTemplate.send(PAYMENTS_FAILED_TOPIC, order.getId().toString(), payload);
        } catch (Exception ex) {
            log.error("Failed to publish PaymentFailed for order {} (traceId={})", order.getId(), traceId, ex);
        }
        // Publish OrderCancelled event for inventory release and notifications
        // Both inventory and notification consumers use this event format
        try {
            OrderCancelled cancelledEvent = new OrderCancelled(order.getId(), order.getSku(), order.getQuantity(), traceId, spanId);
            String cancelledPayload = objectMapper.writeValueAsString(cancelledEvent);
            kafkaTemplate.send(ORDERS_CANCELLED_TOPIC, order.getId().toString(), cancelledPayload);
        } catch (Exception ex) {
            log.error("Failed to publish OrderCancelled for order {} (traceId={})", order.getId(), traceId, ex);
        }
        log.warn("Order {} cancelled due to payment failure: {} (traceId={})", order.getId(), reason, traceId);
    }

    private String getCurrentTraceId() {
        var span = tracer.currentSpan();
        return span != null ? span.context().traceId() : "unknown";
    }

    private String getCurrentSpanId() {
        var span = tracer.currentSpan();
        return span != null ? span.context().spanId() : "unknown";
    }

    private String extractTraceId(String traceparent) {
        // W3C traceparent format: version-trace-id-span-id-flags
        // Example: 00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01
        String[] parts = traceparent.split("-");
        return parts.length >= 2 ? parts[1] : "unknown";
    }

    private String extractSpanId(String traceparent) {
        String[] parts = traceparent.split("-");
        return parts.length >= 3 ? parts[2] : "unknown";
    }
}
