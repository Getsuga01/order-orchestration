package com.portfolio.notification.consumer;

import java.util.UUID;

/**
 * Event published when a payment completes successfully.
 * Consumed by the notification context to send a confirmation.
 */
public record PaymentCompleted(UUID orderId, UUID paymentId, String traceId, String spanId) {}