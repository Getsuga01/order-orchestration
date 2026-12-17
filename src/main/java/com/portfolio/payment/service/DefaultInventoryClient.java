package com.portfolio.payment.service;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * No-op {@link InventoryClient} used until the inventory context (Task 4) provides a
 * real implementation.
 */
@Component
public class DefaultInventoryClient implements InventoryClient {

    private static final Logger log = LoggerFactory.getLogger(DefaultInventoryClient.class);

    @Override
    public void release(UUID orderId) {
        log.info("Releasing inventory for order {} (no-op until inventory context is integrated)", orderId);
    }
}
