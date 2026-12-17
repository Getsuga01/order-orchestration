package com.portfolio.payment.service;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * External payment gateway port.
 *
 * <p>Implementations call the real gateway. This module ships with
 * {@link SimulatedPaymentGateway} for development and tests. A successful charge
 * returns normally; a rejected charge throws an exception.
 */
public interface PaymentGateway {

    void charge(UUID orderId, BigDecimal amount);
}
