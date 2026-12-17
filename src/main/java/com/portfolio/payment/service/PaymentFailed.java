package com.portfolio.payment.service;

import java.util.UUID;

/**
 * Event published by the payment saga when a payment fails. Triggers order
 * compensation (cancel order + release inventory).
 */
public record PaymentFailed(UUID orderId, String reason, UUID paymentId, String traceId, String spanId) {}
