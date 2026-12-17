package com.portfolio.inventory.consumer;

import java.util.UUID;

/**
 * Event published when an order is cancelled. Consumed by the inventory context to
 * release previously reserved stock.
 *
 * <p>Trace context fields (traceId, spanId) are included for distributed tracing.
 */
public record OrderCancelled(UUID orderId, String sku, int quantity, String traceId, String spanId) {}