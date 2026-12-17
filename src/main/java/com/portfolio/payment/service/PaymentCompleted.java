package com.portfolio.payment.service;

import java.util.UUID;

/**
 * Event published by the payment saga when a payment completes successfully.
 */
public record PaymentCompleted(UUID orderId, UUID paymentId, String traceId, String spanId) {}
