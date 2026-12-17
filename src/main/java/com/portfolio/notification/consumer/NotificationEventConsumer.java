package com.portfolio.notification.consumer;

import com.portfolio.inventory.consumer.OrderCancelled;
import com.portfolio.notification.service.NotificationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

/**
 * Kafka consumer for payment and order events that triggers notifications.
 *
 * <p>Features:
 * <ul>
 *   <li>Manual acknowledgment for exactly-once processing semantics</li>
 *   <li>Idempotency by event ID using an in-memory deduplication cache</li>
 *   <li>Poison-pill handling: malformed messages are acknowledged to prevent
 *       infinite retry loops</li>
 *   <li>Trace context propagation via W3C traceparent headers</li>
 * </ul>
 *
 * <p>Events consumed:
 * <ul>
 *   <li>{@code payments.completed} - sends payment confirmation email</li>
 *   <li>{@code payments.failed} - sends payment failure email</li>
 *   <li>{@code orders.cancelled} - sends order cancellation SMS</li>
 * </ul>
 */
@Component
public class NotificationEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(NotificationEventConsumer.class);

    private static final int IDEMPOTENCY_CACHE_MAX_SIZE = 10000;

    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;

    // In-memory deduplication cache. In production, use Redis or a database table
    // for persistence across restarts and horizontal scaling.
    private final Set<String> processedEventIds = ConcurrentHashMap.newKeySet(IDEMPOTENCY_CACHE_MAX_SIZE);

    public NotificationEventConsumer(NotificationService notificationService, ObjectMapper objectMapper, Tracer tracer) {
        this.notificationService = notificationService;
        this.objectMapper = objectMapper;
        this.tracer = tracer;
    }

    /**
     * Consumes {@code PaymentCompleted} events from the {@code payments.completed} topic.
     *
     * @param payload JSON event payload
     * @param traceparent W3C traceparent header for trace propagation
     * @param ack manual acknowledgment handle
     */
    @KafkaListener(topics = "payments.completed", groupId = "order-orchestration-notifications", containerFactory = "kafkaListenerContainerFactory")
    public void onPaymentCompleted(@Payload String payload,
                                   @Header(KafkaHeaders.RECEIVED_HEADERS) org.springframework.messaging.MessageHeaders headers,
                                   Acknowledgment ack) {
        try {
            String traceparent = headers.get("traceparent", String.class);
            PaymentCompleted event = objectMapper.readValue(payload, PaymentCompleted.class);
            if ((event.traceId() == null || event.traceId().isEmpty()) && traceparent != null) {
                String traceId = extractTraceId(traceparent);
                String spanId = extractSpanId(traceparent);
                event = new PaymentCompleted(event.orderId(), event.paymentId(), traceId, spanId);
            }
            processPaymentCompleted(event);
            ack.acknowledge();
        } catch (Exception ex) {
            handleError("payments.completed", payload, ex, ack);
        }
    }

    /**
     * Consumes {@code PaymentFailed} events from the {@code payments.failed} topic.
     *
     * @param payload JSON event payload
     * @param traceparent W3C traceparent header for trace propagation
     * @param ack manual acknowledgment handle
     */
    @KafkaListener(topics = "payments.failed", groupId = "order-orchestration-notifications", containerFactory = "kafkaListenerContainerFactory")
    public void onPaymentFailed(@Payload String payload,
                                @Header(KafkaHeaders.RECEIVED_HEADERS) org.springframework.messaging.MessageHeaders headers,
                                Acknowledgment ack) {
        try {
            String traceparent = headers.get("traceparent", String.class);
            PaymentFailed event = objectMapper.readValue(payload, PaymentFailed.class);
            if ((event.traceId() == null || event.traceId().isEmpty()) && traceparent != null) {
                String traceId = extractTraceId(traceparent);
                String spanId = extractSpanId(traceparent);
                event = new PaymentFailed(event.orderId(), event.reason(), event.paymentId(), traceId, spanId);
            }
            processPaymentFailed(event);
            ack.acknowledge();
        } catch (Exception ex) {
            handleError("payments.failed", payload, ex, ack);
        }
    }

    /**
     * Consumes {@code OrderCancelled} events from the {@code orders.cancelled} topic.
     *
     * @param payload JSON event payload
     * @param traceparent W3C traceparent header for trace propagation
     * @param ack manual acknowledgment handle
     */
    @KafkaListener(topics = "orders.cancelled", groupId = "order-orchestration-notifications", containerFactory = "kafkaListenerContainerFactory")
    public void onOrderCancelled(@Payload String payload,
                                 @Header(KafkaHeaders.RECEIVED_HEADERS) org.springframework.messaging.MessageHeaders headers,
                                 Acknowledgment ack) {
        try {
            String traceparent = headers.get("traceparent", String.class);
            OrderCancelled event = objectMapper.readValue(payload, OrderCancelled.class);
            if ((event.traceId() == null || event.traceId().isEmpty()) && traceparent != null) {
                String traceId = extractTraceId(traceparent);
                String spanId = extractSpanId(traceparent);
                event = new OrderCancelled(event.orderId(), event.sku(), event.quantity(), traceId, spanId);
            }
            processOrderCancelled(event);
            ack.acknowledge();
        } catch (Exception ex) {
            handleError("orders.cancelled", payload, ex, ack);
        }
    }

    private void processPaymentCompleted(PaymentCompleted event) {
        if (isDuplicate(event.traceId() + ":" + event.paymentId())) {
            log.debug("Duplicate PaymentCompleted event ignored: traceId={}, paymentId={}, orderId={}",
                    event.traceId(), event.paymentId(), event.orderId());
            return;
        }
        notificationService.sendPaymentCompletedNotification(
                event.orderId(), event.paymentId(), event.traceId(), event.spanId());
        markProcessed(event.traceId() + ":" + event.paymentId());
        log.info("Sent payment completed notification for order {} (traceId={})", event.orderId(), event.traceId());
    }

    private void processPaymentFailed(PaymentFailed event) {
        if (isDuplicate(event.traceId() + ":" + event.paymentId())) {
            log.debug("Duplicate PaymentFailed event ignored: traceId={}, paymentId={}, orderId={}",
                    event.traceId(), event.paymentId(), event.orderId());
            return;
        }
        notificationService.sendPaymentFailedNotification(
                event.orderId(), event.reason(), event.paymentId(), event.traceId(), event.spanId());
        markProcessed(event.traceId() + ":" + event.paymentId());
        log.info("Sent payment failed notification for order {}: {} (traceId={})", event.orderId(), event.reason(), event.traceId());
    }

    private void processOrderCancelled(OrderCancelled event) {
        if (isDuplicate(event.traceId() + ":" + event.orderId())) {
            log.debug("Duplicate OrderCancelled event ignored: traceId={}, orderId={}",
                    event.traceId(), event.orderId());
            return;
        }
        // SKU and quantity may be null/0 if cancelled before inventory reservation
        String sku = event.sku() != null ? event.sku() : "unknown";
        int qty = event.quantity() > 0 ? event.quantity() : 0;
        notificationService.sendOrderCancelledNotification(
                event.orderId(), sku, qty, event.traceId(), event.spanId());
        markProcessed(event.traceId() + ":" + event.orderId());
        log.info("Sent order cancelled notification for order {}: sku={}, qty={} (traceId={})",
                event.orderId(), sku, qty, event.traceId());
    }

    private boolean isDuplicate(String eventKey) {
        return !processedEventIds.add(eventKey);
    }

    private void markProcessed(String eventKey) {
        if (processedEventIds.size() > IDEMPOTENCY_CACHE_MAX_SIZE) {
            log.warn("Idempotency cache reached max size {}, consider using Redis for production", IDEMPOTENCY_CACHE_MAX_SIZE);
        }
    }

    private void handleError(String topic, String payload, Exception ex, Acknowledgment ack) {
        if (ex instanceof com.fasterxml.jackson.core.JsonProcessingException) {
            // Poison pill: malformed JSON that will never parse correctly
            log.error("Poison pill detected on topic {}: invalid JSON payload. Acknowledging to prevent retry loop. Payload: {}",
                    topic, payload, ex);
            ack.acknowledge();
        } else {
            // Transient error (e.g., DB contention, temporary network issue)
            // Do NOT acknowledge - let Kafka retry with backoff
            log.error("Transient error processing event from topic {}: {}. Not acknowledging, will retry.",
                    topic, ex.getMessage(), ex);
            throw new RuntimeException("Failed to process event from " + topic, ex);
        }
    }

    private String extractTraceId(String traceparent) {
        String[] parts = traceparent.split("-");
        return parts.length >= 2 ? parts[1] : "unknown";
    }

    private String extractSpanId(String traceparent) {
        String[] parts = traceparent.split("-");
        return parts.length >= 3 ? parts[2] : "unknown";
    }
}