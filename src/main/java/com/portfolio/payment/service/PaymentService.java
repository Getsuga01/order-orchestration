package com.portfolio.payment.service;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import com.portfolio.payment.domain.Payment;
import com.portfolio.payment.domain.PaymentRepository;

/**
 * Charges a payment through an external gateway protected by a Resilience4j circuit
 * breaker.
 *
 * <p>Each payment attempt is persisted as a {@link Payment} row (PENDING then
 * COMPLETED/FAILED) in its own transaction so the outcome is recorded even when the
 * surrounding saga transaction rolls back. Success and failure outcomes are recorded as
 * Micrometer counters {@code payment.charge.success} and {@code payment.charge.failure}.
 */
@Service
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final PaymentGateway paymentGateway;
    private final CircuitBreaker circuitBreaker;
    private final Counter successCounter;
    private final Counter failureCounter;

    public PaymentService(PaymentRepository paymentRepository,
                          PaymentGateway paymentGateway,
                          CircuitBreaker circuitBreaker,
                          MeterRegistry meterRegistry) {
        this.paymentRepository = paymentRepository;
        this.paymentGateway = paymentGateway;
        this.circuitBreaker = circuitBreaker;
        this.successCounter = Counter.builder("payment.charge.success").register(meterRegistry);
        this.failureCounter = Counter.builder("payment.charge.failure").register(meterRegistry);
    }

    /**
     * Charges {@code amount} for {@code orderId}.
     *
     * @return the persisted payment in a terminal state (COMPLETED or FAILED)
     * @throws PaymentException when the gateway rejects the charge or the circuit breaker
     *         is open
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Payment charge(UUID orderId, BigDecimal amount) {
        Payment payment = new Payment(orderId, amount);
        paymentRepository.saveAndFlush(payment);

        try {
            circuitBreaker.executeSupplier(() -> {
                paymentGateway.charge(orderId, amount);
                return Boolean.TRUE;
            });
            payment.complete("gw-" + payment.getId());
            paymentRepository.saveAndFlush(payment);
            successCounter.increment();
            return payment;
        } catch (Exception ex) {
            payment.fail(ex.getMessage());
            paymentRepository.saveAndFlush(payment);
            failureCounter.increment();
            throw new PaymentException(
                    "Payment failed for order " + orderId + ": " + ex.getMessage(), ex);
        }
    }
}
