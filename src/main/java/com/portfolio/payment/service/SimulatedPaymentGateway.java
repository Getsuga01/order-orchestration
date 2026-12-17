package com.portfolio.payment.service;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Simulated external payment gateway.
 *
 * <p>Approves charges by default. Use {@link #setFailUntil(int)} to make the first N
 * charges fail, which exercises the saga compensation and the circuit breaker.
 */
@Component
public class SimulatedPaymentGateway implements PaymentGateway {

    private final AtomicInteger chargeCount = new AtomicInteger();
    private int failUntil;

    public SimulatedPaymentGateway() {
        this.failUntil = 0;
    }

    public void setFailUntil(int failUntil) {
        this.failUntil = failUntil;
    }

    @Override
    public void charge(UUID orderId, BigDecimal amount) {
        if (chargeCount.incrementAndGet() <= failUntil) {
            throw new IllegalStateException("simulated gateway unavailable");
        }
    }
}
