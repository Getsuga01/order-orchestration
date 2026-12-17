package com.portfolio.notification.service;

import com.portfolio.notification.domain.Notification;
import com.portfolio.notification.domain.NotificationRepository;
import com.portfolio.notification.domain.Notification.Status;
import com.portfolio.notification.domain.Notification.Type;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Service for sending notifications (email/SMS simulation).
 *
 * <p>Logs notifications with trace context for observability. In production this would
 * integrate with actual email/SMS providers (SendGrid, Twilio, etc.).
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notificationRepository;
    private final Tracer tracer;

    public NotificationService(NotificationRepository notificationRepository, Tracer tracer) {
        this.notificationRepository = notificationRepository;
        this.tracer = tracer;
    }

    /**
     * Sends an email notification for a payment completion.
     *
     * @param orderId the order ID
     * @param paymentId the payment ID
     * @param traceId the distributed trace ID
     * @param spanId the parent span ID
     */
    @Transactional
    public void sendPaymentCompletedNotification(UUID orderId, UUID paymentId, String traceId, String spanId) {
        String subject = "Payment Completed - Order " + orderId;
        String body = String.format("""
                Your payment for order %s has been processed successfully.
                Payment ID: %s
                Trace ID: %s
                """, orderId, paymentId, traceId);

        sendNotification(Type.EMAIL, "customer@example.com", subject, body, traceId, spanId);
    }

    /**
     * Sends an email notification for a payment failure.
     *
     * @param orderId the order ID
     * @param reason the failure reason
     * @param paymentId the payment ID (may be null)
     * @param traceId the distributed trace ID
     * @param spanId the parent span ID
     */
    @Transactional
    public void sendPaymentFailedNotification(UUID orderId, String reason, UUID paymentId, String traceId, String spanId) {
        String subject = "Payment Failed - Order " + orderId;
        String body = String.format("""
                Your payment for order %s could not be processed.
                Reason: %s
                Payment ID: %s
                Trace ID: %s
                Please try again or contact support.
                """, orderId, reason, paymentId, traceId);

        sendNotification(Type.EMAIL, "customer@example.com", subject, body, traceId, spanId);
    }

    /**
     * Sends an SMS notification for an order cancellation.
     *
     * @param orderId the order ID
     * @param sku the product SKU
     * @param quantity the quantity
     * @param traceId the distributed trace ID
     * @param spanId the parent span ID
     */
    @Transactional
    public void sendOrderCancelledNotification(UUID orderId, String sku, int quantity, String traceId, String spanId) {
        String subject = "Order Cancelled - Order " + orderId;
        String body = String.format("""
                Your order %s has been cancelled.
                Item: %s x%d
                Trace ID: %s
                Inventory has been released.
                """, orderId, sku, quantity, traceId);

        sendNotification(Type.SMS, "+15551234567", subject, body, traceId, spanId);
    }

    /**
     * Core method to send a notification and persist the record.
     *
     * @param type the notification type (EMAIL or SMS)
     * @param recipient the recipient address/phone
     * @param subject the notification subject
     * @param body the notification body
     * @param traceId the distributed trace ID
     * @param spanId the parent span ID
     */
    private void sendNotification(Type type, String recipient, String subject, String body, String traceId, String spanId) {
        var currentSpan = tracer.currentSpan();
        String effectiveTraceId = traceId != null ? traceId : (currentSpan != null ? currentSpan.context().traceId() : "unknown");
        String effectiveSpanId = spanId != null ? spanId : (currentSpan != null ? currentSpan.context().spanId() : "unknown");

        Notification notification = new Notification(
                UUID.randomUUID(),
                type,
                recipient,
                subject,
                body,
                effectiveTraceId,
                effectiveSpanId
        );

        try {
            // Simulate sending the notification
            log.info("Sending {} notification to {}: subject='{}', traceId={}, spanId={}",
                    type.name().toLowerCase(), recipient, subject, effectiveTraceId, effectiveSpanId);

            // In production: integrate with email/SMS provider here
            // emailProvider.send(recipient, subject, body);
            // smsProvider.send(recipient, body);

            notification.setStatus(Status.SENT);
            notification.setSentAt(java.time.Instant.now());
            notificationRepository.save(notification);

            log.info("{} notification sent successfully for traceId={}", type.name(), effectiveTraceId);
        } catch (Exception ex) {
            notification.setStatus(Status.FAILED);
            notification.setErrorMessage(ex.getMessage());
            notificationRepository.save(notification);
            log.error("Failed to send {} notification: traceId={}, error={}",
                    type.name(), effectiveTraceId, ex.getMessage(), ex);
            throw ex;
        }
    }
}