package com.portfolio.notification.consumer;

import java.util.UUID;

/**
 * Event published when a payment fails.
 * Consumed by the notification context to send a failure notification.
 */
public record PaymentFailed(UUID orderId, String reason, UUID paymentId, String traceId, String spanId) {}