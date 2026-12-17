package com.portfolio.inventory.service;

import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.portfolio.inventory.domain.Inventory;
import com.portfolio.inventory.domain.InventoryRepository;

/**
 * Service for managing inventory reservations and releases.
 *
 * <p>Uses optimistic locking (via {@code @Version}) with retry on contention. All
 * operations are transactional and delegate to atomic update queries in
 * {@link InventoryRepository} to avoid race conditions.
 */
@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final InventoryRepository inventoryRepository;

    public InventoryService(InventoryRepository inventoryRepository) {
        this.inventoryRepository = inventoryRepository;
    }

    /**
     * Reserves the given quantity for a SKU. Creates the inventory record if it doesn't
     * exist with default available=0 (reservation will fail if insufficient stock).
     *
     * @throws IllegalStateException if insufficient available stock
     * @throws OptimisticLockingFailureException on concurrent modification after retries
     */
    @Retryable(retryFor = OptimisticLockingFailureException.class, maxAttempts = 3, backoff = @Backoff(delay = 50))
    @Transactional
    public void reserve(String sku, int quantity) {
        if (quantity <= 0) {
            log.debug("Ignoring reserve with non-positive quantity for SKU {}", sku);
            return;
        }
        int updated = inventoryRepository.reserve(sku, quantity);
        if (updated == 0) {
            // Check if SKU exists to give a better error message
            Optional<Inventory> existing = inventoryRepository.findById(sku);
            if (existing.isEmpty()) {
                // Auto-create with 0 available; reservation will fail with clear message
                Inventory created = new Inventory(sku, 0, 0);
                inventoryRepository.save(created);
            }
            // Retry the reserve after potential auto-create
            updated = inventoryRepository.reserve(sku, quantity);
            if (updated == 0) {
                int available = inventoryRepository.availableFor(sku);
                throw new IllegalStateException("Insufficient stock for SKU " + sku + ": available=" + available + ", requested=" + quantity);
            }
        }
        log.debug("Reserved {} units for SKU {}", quantity, sku);
    }

    /**
     * Releases the given quantity for a SKU.
     *
     * @throws IllegalStateException if insufficient reserved stock to release
     * @throws OptimisticLockingFailureException on concurrent modification after retries
     */
    @Retryable(retryFor = OptimisticLockingFailureException.class, maxAttempts = 3, backoff = @Backoff(delay = 50))
    @Transactional
    public void release(String sku, int quantity) {
        if (quantity <= 0) {
            log.debug("Ignoring release with non-positive quantity for SKU {}", sku);
            return;
        }
        int updated = inventoryRepository.release(sku, quantity);
        if (updated == 0) {
            Optional<Inventory> existing = inventoryRepository.findById(sku);
            if (existing.isEmpty()) {
                log.warn("Cannot release for non-existent SKU {}", sku);
                return; // Idempotent: releasing for unknown SKU is a no-op
            }
            int reserved = inventoryRepository.reservedFor(sku);
            throw new IllegalStateException("Cannot release more than reserved for SKU " + sku + ": reserved=" + reserved + ", requested=" + quantity);
        }
        log.debug("Released {} units for SKU {}", quantity, sku);
    }

    /**
     * Returns the available quantity for a SKU, or 0 if not found.
     */
    @Transactional(readOnly = true)
    public int getAvailable(String sku) {
        return inventoryRepository.availableFor(sku);
    }

    /**
     * Returns the reserved quantity for a SKU, or 0 if not found.
     */
    @Transactional(readOnly = true)
    public int getReserved(String sku) {
        return inventoryRepository.reservedFor(sku);
    }
}