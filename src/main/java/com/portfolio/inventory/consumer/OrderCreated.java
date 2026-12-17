package com.portfolio.inventory.consumer;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Event published when an order is created. Consumed by the inventory context to
 * reserve stock for the ordered SKU.
 *
 * <p>This event includes all fields from the order outbox (payment + inventory fields)
 * so both payment saga and inventory consumer can deserialize the same event.
 * Fields not needed by inventory (idempotencyKey, total, status) are ignored.
 *
 * <p>Trace context fields (traceId, spanId) are included for distributed tracing.
 */
public record OrderCreated(UUID orderId, String idempotencyKey, BigDecimal total, String status, String sku, int quantity, String traceId, String spanId) {}