package com.portfolio.payment.service;

/**
 * Thrown by {@link PaymentService} when a payment cannot be processed, either because
 * the gateway rejected it or the circuit breaker is open.
 */
public class PaymentException extends RuntimeException {

    public PaymentException(String message) {
        super(message);
    }

    public PaymentException(String message, Throwable cause) {
        super(message, cause);
    }
}
