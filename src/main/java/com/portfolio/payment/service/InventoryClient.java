package com.portfolio.payment.service;

import java.util.UUID;

/**
 * Port to the inventory context. Releases stock reserved for a compensated (cancelled)
 * order.
 *
 * <p>Implemented by the inventory context (Task 4). Until then a no-op default is used
 * so the payment context can start and be tested in isolation.
 */
public interface InventoryClient {

    void release(UUID orderId);
}
