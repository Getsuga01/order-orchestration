package com.portfolio.payment.api;

import com.portfolio.payment.domain.Payment;
import com.portfolio.payment.domain.PaymentRepository;
import com.portfolio.payment.service.PaymentService;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Creates payments manually and idempotently.
 *
 * <p>Replaying the same {@code idempotency-key} returns the existing payment without
 * creating a duplicate. When no key is supplied, an existing payment for the same order
 * is returned (one payment attempt per order).
 */
@RestController
@RequestMapping("/payments")
public class PaymentController {

    private final PaymentService paymentService;
    private final PaymentRepository paymentRepository;

    public PaymentController(PaymentService paymentService,
                             PaymentRepository paymentRepository) {
        this.paymentService = paymentService;
        this.paymentRepository = paymentRepository;
    }

    @PostMapping
    @Transactional
    public ResponseEntity<PaymentResponse> createPayment(
            @RequestHeader(value = "idempotency-key", required = false) String idempotencyKey,
            @RequestBody PaymentRequest request) {

        UUID orderId = request.getOrderId();

        if (idempotencyKey != null) {
            Payment existing = paymentRepository.findByIdempotencyKey(idempotencyKey).orElse(null);
            if (existing != null) {
                // Idempotent replay: return the same payment, no duplicate created.
                return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(existing));
            }
        }

        Payment existingByOrder = paymentRepository.findByOrderId(orderId).orElse(null);
        if (existingByOrder != null) {
            return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(existingByOrder));
        }

        Payment payment = paymentService.charge(orderId, request.getAmount());
        if (idempotencyKey != null) {
            payment.setIdempotencyKey(idempotencyKey);
            paymentRepository.save(payment);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(payment));
    }

    private PaymentResponse toResponse(Payment payment) {
        PaymentResponse response = new PaymentResponse();
        response.setId(payment.getId());
        response.setOrderId(payment.getOrderId());
        response.setStatus(payment.getStatus().name());
        response.setAmount(payment.getAmount());
        response.setReference(payment.getReference());
        response.setFailureReason(payment.getFailureReason());
        return response;
    }
}
