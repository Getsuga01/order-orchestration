package com.portfolio.inventory.consumer;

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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.inventory.service.InventoryService;

/**
 * Kafka consumer for order events that mutates inventory state.
 *
 * <p>Features:
 * <ul>
 *   <li>Manual acknowledgment for exactly-once processing semantics</li>
 *   <li>Idempotency by orderId+sku using an in-memory deduplication cache</li>
 *   <li>Poison-pill handling: malformed messages are acknowledged to prevent
 *       infinite retry loops (they would be sent to a DLQ in production)</li>
 *   <li>Trace context propagation via W3C traceparent headers</li>
 * </ul>
 *
 * <p>Events consumed:
 * <ul>
 *   <li>{@code orders.created} - reserves inventory for the ordered SKU</li>
 *   <li>{@code orders.cancelled} - releases previously reserved inventory</li>
 * </ul>
 */
@Component
public class OrderEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(OrderEventConsumer.class);

    private static final int IDEMPOTENCY_CACHE_MAX_SIZE = 10000;

    private final InventoryService inventoryService;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;

    // In-memory deduplication cache. In production, use Redis or a database table
    // for persistence across restarts and horizontal scaling.
    private final Set<String> processedEventKeys = ConcurrentHashMap.newKeySet(IDEMPOTENCY_CACHE_MAX_SIZE);

    public OrderEventConsumer(InventoryService inventoryService, ObjectMapper objectMapper, Tracer tracer) {
        this.inventoryService = inventoryService;
        this.objectMapper = objectMapper;
        this.tracer = tracer;
    }

    /**
     * Consumes {@code OrderCreated} events from the {@code orders.created} topic.
     *
     * @param payload JSON event payload
     * @param traceparent W3C traceparent header for trace propagation
     * @param ack manual acknowledgment handle
     */
    @KafkaListener(topics = "orders.created", groupId = "order-orchestration-inventory", containerFactory = "kafkaListenerContainerFactory")
    public void onOrderCreated(@Payload String payload,
                               @Header(KafkaHeaders.RECEIVED_HEADERS) org.springframework.messaging.MessageHeaders headers,
                               Acknowledgment ack) {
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
            processOrderCreated(event);
            ack.acknowledge();
        } catch (Exception ex) {
            handleError("orders.created", payload, ex, ack);
        }
    }

    /**
     * Consumes {@code OrderCancelled} events from the {@code orders.cancelled} topic.
     *
     * @param payload JSON event payload
     * @param traceparent W3C traceparent header for trace propagation
     * @param ack manual acknowledgment handle
     */
    @KafkaListener(topics = "orders.cancelled", groupId = "order-orchestration-inventory", containerFactory = "kafkaListenerContainerFactory")
    public void onOrderCancelled(@Payload String payload,
                                 @Header(KafkaHeaders.RECEIVED_HEADERS) org.springframework.messaging.MessageHeaders headers,
                                 Acknowledgment ack) {
        try {
            String traceparent = headers.get("traceparent", String.class);
            OrderCancelled event = objectMapper.readValue(payload, OrderCancelled.class);
            // If event doesn't have trace context, extract from header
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

    private void processOrderCreated(OrderCreated event) {
        String eventKey = event.orderId() + ":" + event.sku();
        if (isDuplicate(eventKey)) {
            log.debug("Duplicate OrderCreated event ignored: orderId={}, sku={}, qty={}, traceId={}",
                    event.orderId(), event.sku(), event.quantity(), event.traceId());
            return;
        }
        inventoryService.reserve(event.sku(), event.quantity());
        markProcessed(eventKey);
        log.info("Reserved inventory for order {}: sku={}, qty={}, traceId={}", event.orderId(), event.sku(), event.quantity(), event.traceId());
    }

    private void processOrderCancelled(OrderCancelled event) {
        String eventKey = event.orderId() + ":" + event.sku();
        if (isDuplicate(eventKey)) {
            log.debug("Duplicate OrderCancelled event ignored: orderId={}, sku={}, qty={}, traceId={}",
                    event.orderId(), event.sku(), event.quantity(), event.traceId());
            return;
        }
        inventoryService.release(event.sku(), event.quantity());
        markProcessed(eventKey);
        log.info("Released inventory for order {}: sku={}, qty={}, traceId={}", event.orderId(), event.sku(), event.quantity(), event.traceId());
    }

    private boolean isDuplicate(String eventKey) {
        return !processedEventKeys.add(eventKey);
    }

    private void markProcessed(String eventKey) {
        if (processedEventKeys.size() > IDEMPOTENCY_CACHE_MAX_SIZE) {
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