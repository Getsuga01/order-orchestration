package com.portfolio.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.portfolio.payment.domain.Payment;
import com.portfolio.payment.domain.PaymentRepository;

/**
 * Unit test for {@link PaymentService}.
 *
 * <p>Verifies successful charges, failed-charge recording, and circuit-breaker
 * fail-fast behaviour without a real gateway.
 */
@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentGateway paymentGateway;

    private PaymentService paymentService;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .failureRateThreshold(50.0f)
                .slowCallRateThreshold(50.0f)
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(2)
                .minimumNumberOfCalls(2)
                .automaticTransitionFromOpenToHalfOpenEnabled(false)
                .build();
        CircuitBreaker circuitBreaker = CircuitBreaker.of("payment-gateway-test", config);
        meterRegistry = new SimpleMeterRegistry();
        paymentService = new PaymentService(paymentRepository, paymentGateway, circuitBreaker, meterRegistry);
    }

    @Test
    void charge_successRecordsCompletedPaymentAndSuccessMetric() {
        UUID orderId = UUID.randomUUID();
        when(paymentRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        Payment payment = paymentService.charge(orderId, new BigDecimal("100.00"));

        assertThat(payment.getStatus()).isEqualTo(Payment.Status.COMPLETED);
        assertThat(payment.getOrderId()).isEqualTo(orderId);
        assertThat(payment.getReference()).startsWith("gw-");
        verify(paymentGateway).charge(orderId, new BigDecimal("100.00"));
        assertThat(meterRegistry.counter("payment.charge.success").count()).isEqualTo(1);
        assertThat(meterRegistry.counter("payment.charge.failure").count()).isEqualTo(0);
    }

    @Test
    void charge_failureRecordsFailedPaymentAndFailureMetric() {
        UUID orderId = UUID.randomUUID();
        when(paymentRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new IllegalStateException("gateway down")).when(paymentGateway).charge(any(), any());

        assertThatThrownBy(() -> paymentService.charge(orderId, new BigDecimal("50.00")))
                .isInstanceOf(PaymentException.class)
                .hasMessageContaining("gateway down");

        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository, times(2)).saveAndFlush(captor.capture());
        List<Payment> saved = captor.getAllValues();
        Payment last = saved.get(saved.size() - 1);
        assertThat(last.getStatus()).isEqualTo(Payment.Status.FAILED);
        assertThat(last.getFailureReason()).contains("gateway down");
        assertThat(meterRegistry.counter("payment.charge.failure").count()).isEqualTo(1);
        assertThat(meterRegistry.counter("payment.charge.success").count()).isEqualTo(0);
    }

    @Test
    void charge_circuitBreakerOpenFailsFastWithoutCallingGateway() {
        UUID orderId = UUID.randomUUID();
        when(paymentRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new IllegalStateException("down")).when(paymentGateway).charge(any(), any());

        // Two failures open the circuit (window size 2, failure rate threshold 50%).
        assertThatThrownBy(() -> paymentService.charge(orderId, new BigDecimal("10.00")))
                .isInstanceOf(PaymentException.class);
        assertThatThrownBy(() -> paymentService.charge(orderId, new BigDecimal("10.00")))
                .isInstanceOf(PaymentException.class);

        // Circuit is now open: the next call fails fast and the gateway is not invoked.
        assertThatThrownBy(() -> paymentService.charge(orderId, new BigDecimal("10.00")))
                .isInstanceOf(PaymentException.class);
        verify(paymentGateway, times(2)).charge(any(), any());
    }
}
