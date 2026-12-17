package com.portfolio.payment.service;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Event published by the order context (via the transactional outbox) when an order is
 * created. Consumed by the payment saga to initiate payment and by inventory to reserve stock.
 *
 * <p>Includes all fields needed by both payment and inventory contexts.
 */
public record OrderCreated(UUID orderId, String idempotencyKey, BigDecimal total, String status, String sku, int quantity, String traceId, String spanId) {}
